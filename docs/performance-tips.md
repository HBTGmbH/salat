# Performance Tips

Praxisregeln aus konkreten Messungen an Salat. Jeder Abschnitt beschreibt ein Muster, das
auf Testdaten unsichtbar ist und erst mit Produktionsdatenmengen auffällt.

Wie gemessen wird: Profil `local-qa` (produktionsnahe Antwortzeiten) und das Overlay
`sqltrace` (jedes Statement mit Laufzeit) — siehe [ADR-0020](adr/0020-local-qa-profil-fuer-performancemessungen.md)
und den Abschnitt „Measuring response times locally" in der [README](../README.md).

Faustregel für die Interpretation: **Nicht die Dauer einzelner Statements zählt, sondern ihre
Anzahl.** Ein Request mit 768 Statements, von denen keines länger als 20 ms braucht, ist
langsam wegen der 768 Roundtrips — kein Index und kein `OPTIMIZE TABLE` behebt das.

---

## 1. Konvertierte Attribute brauchen `equals`/`hashCode`

**Regel:** Jede Klasse, die über einen `AttributeConverter` auf eine Spalte gemappt wird, muss
`equals` und `hashCode` mit Wertesemantik implementieren.

Hibernate entscheidet per `equals` gegen eine Kopie des Ladezustands, ob eine Entity schmutzig
ist. Fehlt die Wertesemantik, greift Identitätsvergleich, der Vergleich schlägt immer fehl, und
die Entity gilt bei **jedem** Flush als geändert.

Gemessener Fall: `UserPreference.settings` ist per `@Convert(UserPreferenceConverter.class)` auf
`UserPreferenceMap` gemappt. Die Klasse war unveränderlich, hatte aber kein `equals`. Folge:
**90 `UPDATE`-Statements pro GET-Request auf das Dashboard**, ohne dass irgendetwas geändert
wurde. Nach Ergänzen von `equals`/`hashCode`: 0.

Verschärfend kommt hinzu: Mit `open-in-view: true` lebt der Persistence Context über das
komplette Rendering, und jede Query in einer nicht-`readOnly`-Transaktion löst einen Auto-Flush
aus. Eine dauerhaft „schmutzige" Entity erzeugt damit ein UPDATE pro Query im Request.

**Prüfen:** Neue `AttributeConverter` immer zusammen mit `equals`/`hashCode` auf dem Domain-Typ
einführen. Ein fehlendes `equals` bricht keinen Test — es kostet nur stillschweigend Schreibzugriffe.

## 2. `@ManyToOne` über `@JoinTable` ist EAGER und erzeugt N+1

`@ManyToOne` ist ohne `fetch`-Angabe **EAGER**. Geht die Assoziation über eine `@JoinTable`,
löst Hibernate sie nicht per Join auf, sondern mit einem Sekundär-Select **pro Zeile**.

Gemessener Fall: `Employee.salatUser` (`@ManyToOne` + `@JoinTable`). Ein `findAll()` über 194
Mitarbeiter erzeugte 194 zusätzliche `select … from salat_user where id=?`. Bei zwei Aufrufen
pro Request: 389 Statements.

**Lösung:** Repository-Methode mit explizitem Join-Fetch statt `findAll()`:

```java
@Query("SELECT e FROM Employee e LEFT JOIN FETCH e.salatUser")
List<Employee> findAllWithSalatUser();
```

`LEFT JOIN FETCH` statt `JOIN FETCH`, sonst fallen Zeilen ohne Assoziation stillschweigend raus —
das ist eine Verhaltensänderung, kein Performance-Fix.

Die Assoziation stattdessen auf `LAZY` zu stellen hilft **nicht**, wenn der Code sie ohnehin für
jede Zeile dereferenziert: dann entstehen dieselben N Selects, nur später.

## 3. Autorisierung nicht nach dem Laden in Java filtern

Muster: alle Zeilen laden, danach per Java-Stream auf die sichtbaren filtern
(`findAll().stream().filter(auth::isAuthorized)`). Die Datenbank liefert Zeilen, die verworfen
werden, und wenn das Autorisierungsprädikat eine Assoziation dereferenziert, kommt N+1 dazu
(siehe 2.).

Zu finden u. a. in `EmployeeService.getLoginEmployees`, `EmployeecontractDAO`, `EmployeeDAO`,
`TimereportDAO`. Neue Abfragen sollten das Prädikat in die Query ziehen. Vorbild:
`EmployeeorderAuthorization.readable()` (#1380) — dieselbe Regel wie `isAuthorized` als
`Specification`, und ein Test (`EmployeeorderReadableTest`) hält beide für jede Rolle gleich.

Gemessener Fall (#1514): Die Vertragsauswahl jeder Seite unter „Buchungen“ lud alle nicht
verborgenen Verträge und prüfte jeden in Java; weil `Employeecontract.supervisors` EAGER mit
`FetchMode.SELECT` ist, kostete das eine Abfrage je Vertrag, für jede Rolle. Seit
`EmployeecontractRepository.findAllNotHiddenReadable` steht die Sichtbarkeit in der Abfrage, und
Person, Login und Vorgesetzte kommen per `join fetch` mit; die Regel in Java prüft die Zeilen danach
noch einmal, ohne weitere Abfrage. Zusammen mit den Buchungen als Projektion (Regel 10) sank
*Meine Konten* (`local-qa`, Abzug, n=30 nach 10 Aufrufen Warmlauf, abwechselnd gegen `main`):

| Rolle | Statements vorher → nachher | Median vorher → nachher |
|---|---|---|
| Mitarbeiter | 312 → 86 | 308 ms → 185 ms |
| People Lead | 398 → 89 | 388 ms → 215 ms |
| Manager | 192 → 66 | 200 ms → 144 ms |

## 4. ViewHelper werden pro Render mehrfach aufgerufen

Thymeleaf ruft dieselbe Getter-Methode während eines Renders beliebig oft auf. Ein ViewHelper
ohne Puffer macht daraus ebenso viele Queries.

Gemessener Fall: `EmployeeContractSelectorViewHelper.getSelectedContractId()` löste 90
`getCurrentContract`-Queries pro Request aus. Die Nachbarmethode `getViewableContracts()`
pufferte bereits — der Puffer fehlte nur an einer Stelle.

**Regel:** ViewHelper sind `@Scope(SCOPE_REQUEST)`; jeder DB-Zugriff darin gehört in ein
Feld gepuffert. Dabei nur den teuren Zugriff puffern, nicht die gesamte Methode, damit
Vorrangregeln (z. B. `UiState` vor DB-Fallback) erhalten bleiben.

## 5. Stammdaten-Lookups gehören vor die Schleife, nicht in sie

**Regel:** Wird für jede Zeile einer Ergebnismenge ein Stammdatensatz nachgeschlagen, muss die
Nachschlagetabelle einmal geladen und im Speicher aufgelöst werden — nicht per Query pro Zeile.

Betroffen ist jede Methode nach dem Muster `findEffective…(key, date)`: ein Aufruf pro Zeitbuchung,
und wegen der Fallback-Hierarchie bis zu drei Statements pro Aufruf. Auf `order_pricing` mit 283
Zeilen ist die Tabelle klein — die Zeilenzahl, die dagegen aufgelöst wird, ist es nicht.

Gemessener Fall: `/budget/dashboard` löste über 30 aktive Budgetpläne 13.318 Zeitbuchungen auf und
erzeugte damit **37.359 `select … from order_pricing`** von insgesamt 38.871 Statements. Ersetzt
durch `OrderPricingLookup`/`EmployeeCostLookup` (einmal laden, `Map` nach Schlüssel, Datumsfilter im
Speicher): 1 Statement.

Die Fallback-Hierarchie und der Datumsfilter wandern damit aus JPQL nach Java — beides gehört
getestet, sonst verschiebt der Umbau stillschweigend die Semantik. Voraussetzung ist, dass sich
Gültigkeitszeiträume nicht überlappen; das erzwingen die `checkNoOverlap`-Prüfungen beim Speichern.

## 6. Pro-Zeile-Services in einen Batch-Aufruf zusammenfassen

Ein Service, der eine einzelne Entity auswertet, lädt seine Nachbardaten selbst. Über eine Liste
aufgerufen, multipliziert das jede dieser Ladungen mit der Listenlänge.

Gemessener Fall: `computeUtilizationInfo(budget)` lud Kundenauftrag, Unteraufträge und
Zeitbuchungen. Das Dashboard rief es je aktivem Budgetplan auf — bei mehreren Plänen auf demselben
Auftrag dieselben Daten mehrfach. `computeUtilizationInfos(List)` teilte sie danach pro
Auftragsschlüssel und lud den Pricing-Lookup einmal für alle; seit #1222 lädt es alles für alle Pläne
zugleich (siehe 10.).

**Regel:** Neben die Einzelmethode eine Batch-Variante stellen, die die gemeinsamen Ladevorgänge
außerhalb der Schleife erledigt, und Listen-Aufrufer darauf umstellen. Die Einzelmethode bleibt für
Einzelfälle (z. B. `BudgetAlertService`) bestehen und delegiert auf denselben Rechenkern, damit
Einzel- und Batch-Pfad nicht auseinanderlaufen.

## 7. Was Datenbank-Wartung nicht behebt

`ANALYZE TABLE` und `OPTIMIZE TABLE` wurden auf dem Produktionsdatenabzug gemessen:

| | Statements | SQL-Zeit | Antwortzeit (n=30) |
|---|---|---|---|
| Ausgangslage | 768 | 828 ms | 1,654 s ± 0,075 |
| nach `ANALYZE` + `OPTIMIZE` | 768 | 622 ms | 1,654 s ± 0,075 (keine Änderung) |
| nach den Code-Fixes 1–4 | 205 | 272 ms | **0,558 s ± 0,028** |

`OPTIMIZE TABLE` senkte die reine SQL-Zeit, bewegte die Antwortzeit aber **nicht** — der Request
hing nicht daran, wie schnell MySQL antwortet, sondern an der Anzahl der Roundtrips. Erst die
Code-Änderungen wirkten.

Kleine Stichproben täuschen: Bei einer Streuung von sd ≈ 0,4 s sind 12 Messungen zu wenig, um
eine Verbesserung von 6 % von Rauschen zu unterscheiden. Mindestens 30 Messungen nach Warmlauf,
und Mittelwert immer mit Standardfehler angeben.

`/budget/dashboard` nach den Fixes 5–6, gleiche Methodik:

| | Statements | Antwortzeit |
|---|---|---|
| Ausgangslage | 38.871 | 30,086 s ± 0,643 (n=10) |
| nach den Code-Fixes 5–6 | 1.245 | **1,057 s ± 0,005** (n=30) |

Hier reichten 10 Messungen für die Ausgangslage: bei sd ≈ 2 s ist ein Faktor 28 kein Rauschen.
Das ist die Ausnahme, nicht die Regel — je kleiner der erwartete Effekt, desto näher an n=30.

## 8. Ein `or` über zwei Dimensionen liest die ganze Tabelle

Eine Sichtbarkeit aus mehreren Klauseln — „eigene Buchungen **oder** Buchungen auf meinen
Aufträgen", „eigene **oder** fakturierbare" — ist ein `or` über zwei verschiedene Spalten. Dafür
nimmt MySQL keinen der beiden Indizes, sondern liest die Tabelle ganz. Solange die Abfrage zugleich
auf einen Zeitraum eingeschränkt ist, fällt das nicht auf; ohne ihn sind es alle Buchungen seit 2006.

Gemessener Fall (#1127): die Auswahllisten der Buchungsliste, fünf `distinct`-Abfragen über
`timereport` ohne Zeitraum. Betroffen war jede Person mit Auftragsverantwortung und das Backoffice,
im Abzug 37 von 70 aktiven Nicht-Manager-Logins.

| je n=30, Person mit 22 verantworteten Aufträgen | vorher | nachher |
|---|---|---|
| Seitenaufruf | 2,734 s ± 0,005 | **0,324 s ± 0,002** |
| Filterwechsel (HTMX) | 2,637 s ± 0,007 | **0,083 s ± 0,000** |
| Auftragsdialog | 2,679 s ± 0,004 | **0,306 s ± 0,001** |

**Regel:** Wo nur die *Werte* gefragt sind, die in den Buchungen vorkommen, dieselbe Bedingung auf
die kleinere Tabelle anwenden, die dieselben Dimensionen trägt — hier `employeeorder` (20 Tsd.
statt 480 Tsd. Zeilen), mit `exists` auf eine Buchung, damit die Antwort exakt bleibt — und die
Projektionen in einem Durchlauf holen statt in einem je Spalte. Ein Wert, den niemand liest, wird
nicht abgefragt: die fünfte der Abfragen lieferte Ticketnummern, die nirgends verwendet wurden.

## 9. Lokale Verfälschungsfaktoren

* Der `testdb`-Container läuft wie die Produktion mit `innodb_buffer_pool_size=512M` (gesetzt
  im `db`-Dienst beider Compose-Dateien). Mit dem `mysql:8`-Default von 128 MB wäre das bei
  ~485 MB Produktionsdaten der größte lokale Störfaktor — ein älterer Container behält ihn, bis
  er neu erzeugt wird; prüfen mit `SELECT @@innodb_buffer_pool_size`.
* Ohne Profil `local-qa` fehlen Asset-Caching und Thymeleaf-Template-Cache, und der
  Autorisierungs-Cache läuft im Sekundentakt statt stündlich ab.
* Die ersten Requests nach dem Start messen JIT-Compilation, nicht die Anwendung.

## 10. Für Kennzahlen Buchungen als Projektion laden, nicht als Entität

**Regel:** Wo eine Rechnung von einer Buchung nur wenige Werte braucht, liest sie diese Werte als
Record aus einer JPQL-Abfrage (→ ADR-0021) — für alle Pläne oder Aufträge der Seite in einem
Statement —, statt `TimereportDTO`s über den `TimereportDAO` zu laden. Jede Buchungs-Entität zieht
Tag, Vertrag, Person und Mitarbeiterauftrag nach, die meisten davon einzeln, dazu die
Lesefilterung je Buchung.

Gemessener Fall (#1222): `/budget/dashboard` ohne Filter, Rolle Manager, 48 aktive Pläne auf 38
Aufträgen, rund 8.000 Buchungen. Die Auslastung lud Auftrag, Unteraufträge, Buchungen und deren
Zuordnung je Auftrag; allein die Buchungen brachten 445 Selects auf `Employeeorder` und 434 auf
`Referenceday` mit. Ersetzt durch eine Projektion über die Zuordnung (`findPlanBookings`) und je
eine Sammelabfrage für Aufträge, Unteraufträge und aktive Pläne:

| n=40 nach 10 Aufrufen Warmlauf | Statements je Aufruf | davon Auslastung | Auslastung | Antwortzeit (Median) | Mittelwert ± SE |
|---|---|---|---|---|---|
| vorher | 1.311 | 1.209 | 964 ms | 1,203 s | 1,194 s ± 0,021 |
| nachher | 108 | 6 | 54 ms | **0,252 s** | 0,256 s ± 0,004 |

Die sechs Statements der Auslastung bleiben dieselben, ob 6, 42 oder 48 Pläne auf der Seite stehen.
Die reine SQL-Zeit lag schon vorher nur bei rund 220 ms: auch hier kostete nicht die Datenbank,
sondern die Zahl der Roundtrips und das Aufbauen der Entitäten.

## 11. Was jede Zeile einer Liste referenziert, bekommt `@BatchSize`

**Regel:** Eine Entity, auf die viele Zeilen einer Ergebnisliste über ein EAGER-`@ManyToOne` mit
`@Fetch(FetchMode.SELECT)` zeigen, trägt `@BatchSize` an der Klasse. Hibernate lädt die
referenzierten Zeilen dann gesammelt mit `in (…)`, statt ein Select je verschiedenem Ziel zu
schicken, und zwar für jede Abfrage auf die referenzierende Entity, ohne dass sich eine davon ändert.
Wo eine Abfrage nur Werte braucht, bleibt die Projektion (Abschnitt 10) der bessere Weg.

Gemessener Fall (#1617): `Timereport.referenceday`. „Neue Buchung“ las für die Vorschläge
„Letzte Buchungen“ alle Buchungen des Vertrags auf dem Unterauftrag und lud ihre Tage einzeln.
Lokal gegen den Abzug, je Person:

| Seite | Statements vorher | nachher |
|---|---|---|
| Neue Buchung | 81 – 1.378 | 74 – 84 |
| Dashboard | 76 – 127 | 72 – 104 |

Im Betrieb kostet jedes Statement den Weg zur Datenbank. Der wiegt dort schwerer als lokal (#1599).

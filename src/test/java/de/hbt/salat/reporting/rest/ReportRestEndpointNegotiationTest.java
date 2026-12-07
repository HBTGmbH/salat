package de.hbt.salat.reporting.rest;

import static org.hamcrest.Matchers.endsWith;
import static org.mockito.ArgumentMatchers.any;
import static de.hbt.salat.common.exception.ErrorCode.AA_NOT_ATHORIZED;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_ID_NOT_FOUND;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_PARAMETERS_MISSING;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.ACCEPT;
import static org.springframework.http.HttpHeaders.CONTENT_DISPOSITION;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.common.exception.InvalidDataException;
import de.hbt.salat.common.test.FixedClock;
import de.hbt.salat.reporting.domain.ReportDefinition;
import de.hbt.salat.reporting.domain.ReportGroupInfo;
import de.hbt.salat.reporting.domain.ReportResult;
import de.hbt.salat.reporting.domain.ReportResultColumnHeader;
import de.hbt.salat.reporting.domain.ReportResultColumnValue;
import de.hbt.salat.reporting.domain.ReportResultRow;
import de.hbt.salat.reporting.service.ReportExecutionFailedException;
import de.hbt.salat.reporting.service.ReportService;

/**
 * Die Formatwahl hängt am {@code Accept}-Header und damit an der Aushandlung von Spring MVC, nicht an
 * einer Verzweigung im Endpunkt. Diese Prüfung geht deshalb über die Web-Ebene: ein reiner Unit-Test
 * erreicht die Stelle nicht, an der die Zusage des Tickets eingelöst wird.
 *
 * <p>Die Konverter stehen in derselben Reihenfolge wie im laufenden Programm — eigene vor den
 * mitgelieferten, so setzt Spring Boot sie zusammen. Dass JSON trotzdem gewinnt, wenn der Aufrufer
 * keinen Typ nennt, entscheidet allein die Reihenfolge in {@code produces}.
 */
@FixedClock
class ReportRestEndpointNegotiationTest {

  private final ReportService reportService = mock(ReportService.class);
  private final AuthorizedUser authorizedUser = mock(AuthorizedUser.class);

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    when(authorizedUser.isAuthenticated()).thenReturn(true);
    when(reportService.getReportDefinitionById(42L)).thenReturn(definition());
    when(reportService.getGroupOf(any())).thenReturn(ReportGroupInfo.NONE);
    when(reportService.executeChecked(any(), any())).thenReturn(result());

    mockMvc = MockMvcBuilders
        .standaloneSetup(new ReportRestEndpoint(reportService, authorizedUser))
        .setMessageConverters(new ReportDataCsvConverter(), new JacksonJsonHttpMessageConverter())
        .setControllerAdvice(new ReportRestExceptionHandler())
        .build();
  }

  @Test
  void jsonIsTheAnswerToAJsonRequest() throws Exception {
    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "application/json"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/json"))
        .andExpect(content().json("""
            {"report":"Stunden","columns":["auftrag","stunden"],"rows":[["111",7],["222",3]]}
            """));
  }

  @Test
  void csvIsTheAnswerToACsvRequest() throws Exception {
    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "text/csv"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/csv"))
        .andExpect(content().string("""
            "auftrag","stunden"
            "111","7"
            "222","3"
            """))
        .andExpect(header().string(CONTENT_DISPOSITION, endsWith(".csv")));
  }

  @Test
  void aCallerWithoutAPreferenceGetsJson() throws Exception {
    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "*/*"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/json"))
        .andExpect(header().doesNotExist(CONTENT_DISPOSITION));
  }

  @Test
  void theSecondPathServesTheSameEndpoint() throws Exception {
    mockMvc.perform(get("/rest/reports/execute").param("reportId", "42").header(ACCEPT, "text/csv"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/csv"));
  }

  @Test
  void anUnsupportedFormatIsNotAcceptable() throws Exception {
    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "application/xml"))
        .andExpect(status().isNotAcceptable());
  }

  @Test
  void anErrorIsAProblemDocumentAndNotTheHtmlErrorPage() throws Exception {
    when(reportService.getReportDefinitionById(7L)).thenThrow(new InvalidDataException(RP_REPORT_ID_NOT_FOUND, "7"));

    mockMvc.perform(get("/api/reports/execute").param("reportId", "7").header(ACCEPT, "application/json"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").value("RP-0006"))
        .andExpect(jsonPath("$.arguments[0]").value("7"));
  }

  /** The call by name is gone (#1523); the answer names the parameter to use instead. */
  @Test
  void aCallByNameIsRefusedAndNamesTheReportId() throws Exception {
    mockMvc.perform(get("/api/reports/execute").param("report", "Stunden").header(ACCEPT, "application/json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").value("RP-0011"))
        .andExpect(jsonPath("$.arguments[0]").value("reportId"));
  }

  @Test
  void aMissingParameterIsNamedInTheAnswer() throws Exception {
    when(reportService.executeChecked(any(), any()))
        .thenThrow(new InvalidDataException(RP_REPORT_PARAMETERS_MISSING, "jahr, monat"));

    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "application/json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.title").value("RP-0003"))
        .andExpect(jsonPath("$.arguments[0]").value("jahr, monat"));
  }

  /** A report whose SQL fails in the database is a 422 naming the database's message, on both paths (#1598). */
  @Test
  void aReportWhoseSqlFailsIsUnprocessableAndSaysWhy() throws Exception {
    when(reportService.executeChecked(any(), any()))
        .thenThrow(new ReportExecutionFailedException("Stunden", "Table \"NO_SUCH_TABLE\" not found"));

    for (var path : List.of("/api/reports/execute", "/rest/reports/execute")) {
      mockMvc.perform(get(path).param("reportId", "42").header(ACCEPT, "application/json"))
          .andExpect(status().isUnprocessableContent())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.title").value("RP-0005"))
          .andExpect(jsonPath("$.arguments[0]").value("Stunden"))
          .andExpect(jsonPath("$.sqlError").value("Table \"NO_SUCH_TABLE\" not found"));
    }
  }

  @Test
  void aCsvCallerGetsTheErrorToo() throws Exception {
    // without an explicit content type on the problem document this would be a 406
    when(reportService.getReportDefinitionById(7L)).thenThrow(new InvalidDataException(RP_REPORT_ID_NOT_FOUND, "7"));

    mockMvc.perform(get("/api/reports/execute").param("reportId", "7").header(ACCEPT, "text/csv"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }

  @Test
  void withoutAReportIdOrNameTheRequestIsIncompleteAndSaysWhatIsMissing() throws Exception {
    mockMvc.perform(get("/api/reports/execute").header(ACCEPT, "application/json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").value("RP-0008"))
        .andExpect(jsonPath("$.arguments[0]").value("reportId"))
        .andExpect(jsonPath("$.arguments[1]").doesNotExist());
  }

  @Test
  void aReportIsExecutedByItsId() throws Exception {
    when(reportService.getReportDefinitionById(42L)).thenReturn(definition());

    mockMvc.perform(get("/api/reports/execute").param("reportId", "42").header(ACCEPT, "application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.report").value("Stunden"));
  }

  @Test
  void anIdThatIsNotANumberIsAProblemDocument() throws Exception {
    // bound by Spring, the type mismatch would bypass the advice and answer with the error page
    mockMvc.perform(get("/api/reports/execute").param("reportId", "abc").header(ACCEPT, "application/json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.title").value("RP-0007"))
        .andExpect(jsonPath("$.arguments[0]").value("abc"));
  }

  @Test
  void anUnknownIdAndAMissingPermissionAreTwoDifferentAnswers() throws Exception {
    when(reportService.getReportDefinitionById(7L)).thenThrow(new InvalidDataException(RP_REPORT_ID_NOT_FOUND, "7"));
    when(reportService.getReportDefinitionById(8L)).thenThrow(new AuthorizationException(AA_NOT_ATHORIZED));

    mockMvc.perform(get("/api/reports/execute").param("reportId", "7").header(ACCEPT, "application/json"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.title").value("RP-0006"))
        .andExpect(jsonPath("$.arguments[0]").value("7"));
    mockMvc.perform(get("/api/reports/execute").param("reportId", "8").header(ACCEPT, "application/json"))
        .andExpect(status().isForbidden());
  }

  private static ReportDefinition definition() {
    var reportDefinition = new ReportDefinition();
    reportDefinition.setName("Stunden");
    reportDefinition.setSql("select auftrag, stunden from t");
    return reportDefinition;
  }

  private static ReportResult result() {
    return ReportResult.builder()
        .parameters(List.of())
        .columnHeaders(List.of(new ReportResultColumnHeader("auftrag"), new ReportResultColumnHeader("stunden")))
        .row(row("111", 7))
        .row(row("222", 3))
        .build();
  }

  private static ReportResultRow row(String auftrag, int stunden) {
    var row = new ReportResultRow();
    row.getColumnValues().put("auftrag", new ReportResultColumnValue(auftrag));
    row.getColumnValues().put("stunden", new ReportResultColumnValue(stunden));
    return row;
  }

}

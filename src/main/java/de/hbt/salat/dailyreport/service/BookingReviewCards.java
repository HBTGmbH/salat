package de.hbt.salat.dailyreport.service;

import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.BRIDGE_DAYS;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.COMPANY;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.FIRST_BOOKING;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.SAME_DAY;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.TICKETS;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.TOP_ORDERS;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.VACATION;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.VARIETY;
import static de.hbt.salat.dailyreport.service.DailyReportReviewContributor.WORD_OF_YEAR;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.util.DateUtils;
import de.hbt.salat.dailyreport.domain.CompanyBookingFigures;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongPredicate;
import java.util.regex.Pattern;

/**
 * The cards of the year review that come from the bookings (#1626), computed from the bookings of
 * the year as plain values - no Spring, so that every card is tested with a handful of records.
 * Every card answers with nothing where the person has no data for it: the review shows no „0“.
 *
 * <p>Only bookings on standard orders tell about work; absence (vacation, sick leave) and standby
 * stay out of every card but the vacation card, which reads the vacation order alone. Sick days
 * appear nowhere (ADR-0043).
 */
final class BookingReviewCards {

  static final int TOP_ORDERS_SHOWN = 3;
  static final int TOP_TICKETS_SHOWN = 3;
  /** Roughly the characters of a novel of 300 pages, for the company card's comparison. */
  static final int NOVEL_CHARS = 450_000;
  static final int MIN_WORD_LENGTH = 4;
  static final int MIN_WORD_COUNT = 3;
  /** A description is quoted at most this long; a longer one is cut with an ellipsis. */
  static final int QUOTE_LENGTH = 120;
  private static final String DATE_PATTERN = "dd.MM.yyyy";

  private static final Pattern TICKET_KEY = Pattern.compile("\\b[A-Za-z][A-Za-z0-9]*-\\d+\\b");
  private static final Pattern NOT_A_LETTER = Pattern.compile("[^\\p{L}]+");

  /** Words that say nothing on their own, in German and English; what a booking is about is the rest. */
  private static final Set<String> STOPWORDS = Set.copyOf(List.of(
      "aber", "alle", "allem", "allen", "aller", "alles", "also", "andere", "anderen", "auch", "beim", "bereits",
      "besprechung", "bzw", "dabei", "dafür", "damit", "dann", "daran", "darauf", "dass", "dazu", "dein", "deine",
      "dem", "den", "denn", "der", "deren", "des", "dessen", "diese", "diesem", "diesen", "dieser", "dieses", "doch",
      "dort", "durch", "eine", "einem", "einen", "einer", "eines", "einige", "erst", "etwas", "falls", "ganz",
      "gegen", "gemacht", "gewesen", "habe", "haben", "hatte", "hatten", "heute", "hier", "hinter", "ihre", "ihrem",
      "ihren", "ihrer", "immer", "ins", "ist", "jede", "jedem", "jeden", "jeder", "jedes", "jetzt", "kann", "kein",
      "keine", "keinem", "keinen", "keiner", "können", "konnte", "machen", "mehr", "mein", "meine", "meinem",
      "meinen", "meiner", "mit", "muss", "müssen", "nach", "nachdem", "neue", "neuen", "neuer", "neues", "nicht",
      "nichts", "noch", "nur", "ohne", "oder", "schon", "sein", "seine", "seinem", "seinen", "seiner", "sich",
      "sind", "soll", "sollen", "sowie", "sonst", "über", "und", "uns", "unser", "unsere", "unserem", "unseren",
      "unserer", "unter", "viel", "viele", "vom", "von", "vor", "war", "waren", "weil", "weiter", "weitere",
      "weiteren", "weiterer", "welche", "welchem", "welchen", "welcher", "welches", "wenn", "werden", "wieder",
      "wird", "wurde", "wurden", "zum", "zur", "zwischen",
      "about", "after", "again", "also", "and", "are", "been", "before", "being", "between", "both", "but",
      "call", "could", "did", "does", "doing", "done", "during", "each", "for", "from", "further", "had", "has",
      "have", "having", "here", "how", "into", "its", "just", "more", "most", "new", "not", "now", "only",
      "other", "our", "out", "over", "own", "same", "should", "some", "such", "than", "that", "the", "their",
      "them", "then", "there", "these", "they", "this", "those", "through", "under", "until", "very", "was",
      "were", "what", "when", "where", "which", "while", "who", "whom", "why", "will", "with", "would", "your"));

  private BookingReviewCards() {
  }

  /** The first day booked in the year, with what was booked. */
  static Optional<ReviewCard> firstBooking(List<ReviewBooking> standard) {
    return standard.stream().min(comparing(ReviewBooking::day)).map(first -> ReviewCard.of(FIRST_BOOKING,
        List.of(first.day()), List.of(orderLabel(first), quote(first))));
  }

  /** The customer orders booked on most often, by the number of bookings - not by hours. */
  static Optional<ReviewCard> topOrders(List<ReviewBooking> standard) {
    if (standard.isEmpty()) {
      return Optional.empty();
    }
    var byOrder = new LinkedHashMap<Long, ReviewBooking>();
    standard.forEach(booking -> byOrder.putIfAbsent(booking.customerorderId(), booking));
    var counts = standard.stream().collect(groupingBy(ReviewBooking::customerorderId, counting()));
    var top = counts.entrySet().stream()
        .sorted(Map.Entry.<Long, Long>comparingByValue().reversed()
            .thenComparing(entry -> byOrder.get(entry.getKey()).customerorderSign()))
        .limit(TOP_ORDERS_SHOWN)
        .toList();
    var items = top.stream().map(entry -> ReviewCard.Item.of(orderLabel(byOrder.get(entry.getKey())),
        byOrder.get(entry.getKey()).customerShortname(), String.valueOf(entry.getValue()))).toList();
    var first = top.getFirst();
    long share = Math.round(100.0 * first.getValue() / standard.size());
    return Optional.of(new ReviewCard(TOP_ORDERS, List.of(byOrder.get(first.getKey()).customerorderSign()),
        List.of(first.getValue(), share), items));
  }

  /** How many different suborders, orders and customers the year touched - the company itself is no customer. */
  static Optional<ReviewCard> variety(List<ReviewBooking> standard, LongPredicate isOwnCompany) {
    if (standard.isEmpty()) {
      return Optional.empty();
    }
    long suborders = standard.stream().map(ReviewBooking::suborderId).distinct().count();
    long orders = standard.stream().map(ReviewBooking::customerorderId).distinct().count();
    long customers = standard.stream().map(ReviewBooking::customerId).distinct()
        .filter(customerId -> !isOwnCompany.test(customerId)).count();
    return Optional.of(ReviewCard.of(VARIETY, List.of(suborders), List.of(orders, customers)));
  }

  /**
   * The word used most in the descriptions, the longest word, and the longest description itself, with
   * its day and order.
   */
  static Optional<ReviewCard> wordOfYear(List<ReviewBooking> standard) {
    var counts = new HashMap<String, Long>();
    var spellings = new HashMap<String, Map<String, Long>>();
    ReviewBooking longest = null;
    String longestWord = "";
    for (var booking : standard) {
      var description = booking.taskdescription();
      if (description == null || description.isBlank()) {
        continue;
      }
      if (longest == null || description.strip().length() > longest.taskdescription().strip().length()) {
        longest = booking;
      }
      for (var token : NOT_A_LETTER.split(TICKET_KEY.matcher(description).replaceAll(" "))) {
        if (token.length() > longestWord.length()
            || token.length() == longestWord.length() && token.compareTo(longestWord) < 0) {
          longestWord = token;
        }
        var word = token.toLowerCase(Locale.ROOT);
        if (word.length() < MIN_WORD_LENGTH || STOPWORDS.contains(word)) {
          continue;
        }
        counts.merge(word, 1L, Long::sum);
        spellings.computeIfAbsent(word, key -> new HashMap<>()).merge(token, 1L, Long::sum);
      }
    }
    var top = counts.entrySet().stream()
        .filter(entry -> entry.getValue() >= MIN_WORD_COUNT)
        .min(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
    var longestBooking = longest;
    var longestToken = longestWord;
    return top.map(entry -> new ReviewCard(WORD_OF_YEAR, List.of(usualSpelling(spellings.get(entry.getKey()))),
        List.of(entry.getValue(), longestBooking.taskdescription().strip().length(), longestToken, longestToken.length()),
        List.of(ReviewCard.Item.of("„" + longestBooking.taskdescription().strip() + "“",
            DateUtils.format(longestBooking.day(), DATE_PATTERN) + " · " + orderLabel(longestBooking), null))));
  }

  /**
   * How many different tickets the bookings named, and the ones named most, each with its title where
   * the ticket is known - by its key as typed, in upper case, as the ticket list compares.
   */
  static Optional<ReviewCard> tickets(List<String> references, Map<String, String> titlesByKey) {
    if (references.isEmpty()) {
      return Optional.empty();
    }
    var counts = references.stream().collect(groupingBy(reference -> reference, counting()));
    var items = counts.entrySet().stream()
        .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
        .limit(TOP_TICKETS_SHOWN)
        .map(entry -> ReviewCard.Item.of(entry.getKey(), titlesByKey.get(entry.getKey().toUpperCase(Locale.ROOT)),
            String.valueOf(entry.getValue())))
        .toList();
    return Optional.of(new ReviewCard(TICKETS, List.of(counts.size()), List.of(), items));
  }

  /**
   * The share of booked days with a booking entered on that very day, and the longest run of such
   * days in the order of the booked days.
   */
  static Optional<ReviewCard> sameDay(List<ReviewBooking> standard) {
    if (standard.isEmpty()) {
      return Optional.empty();
    }
    var onItsDay = new TreeSet<LocalDate>();
    var bookedDays = new TreeSet<LocalDate>();
    for (var booking : standard) {
      bookedDays.add(booking.day());
      if (booking.isEnteredOnItsDay()) {
        onItsDay.add(booking.day());
      }
    }
    int streak = 0;
    int longest = 0;
    for (var day : bookedDays) {
      streak = onItsDay.contains(day) ? streak + 1 : 0;
      longest = Math.max(longest, streak);
    }
    long share = Math.round(100.0 * onItsDay.size() / bookedDays.size());
    return Optional.of(ReviewCard.of(SAME_DAY, List.of(share), List.of(onItsDay.size(), longest)));
  }

  /**
   * The vacation of the year in days of the contract booked on, and the longest run of vacation days
   * - working days in a row, weekends and public holidays in between bridged. Only the regular
   * vacation: special leave has reasons of its own and is nobody's business.
   */
  static Optional<ReviewCard> vacation(List<ReviewBooking> bookings, LongPredicate isVacationOrder,
      LongPredicate isSpecialLeave, Set<LocalDate> publicHolidays) {
    double days = 0;
    var vacationDays = new TreeSet<LocalDate>();
    for (var booking : regularVacation(bookings, isVacationOrder, isSpecialLeave)) {
      days += (double) booking.duration().toMinutes() / booking.dailyWorkingTime().toMinutes();
      vacationDays.add(booking.day());
    }
    if (vacationDays.isEmpty()) {
      return Optional.empty();
    }
    LocalDate runStart = null;
    LocalDate longestStart = null;
    int run = 0;
    int longest = 0;
    LocalDate previous = null;
    for (var day : vacationDays) {
      if (previous != null && nextWorkingDay(previous, publicHolidays).equals(day)) {
        run++;
      } else {
        run = 1;
        runStart = day;
      }
      if (run > longest) {
        longest = run;
        longestStart = runStart;
      }
      previous = day;
    }
    return Optional.of(ReviewCard.of(VACATION, List.of(Math.round(days * 10) / 10.0), List.of(longest, longestStart)));
  }

  /**
   * How many of the year's bridge days the person bridged: a bridge day is a working day with a free
   * day on either side - a public holiday on at least one of them, a weekend or another holiday on
   * the other. Bridged is a bridge day with vacation on it, or one without any booking at all - a day
   * off from the overtime account. A day with work or sick leave on it is not bridged. Only bridge
   * days up to today and within the span the person booked in count; nothing where none was bridged.
   */
  static Optional<ReviewCard> bridgeDays(List<ReviewBooking> bookings, LongPredicate isVacationOrder,
      LongPredicate isSpecialLeave, Set<LocalDate> publicHolidays, int year, LocalDate today) {
    if (bookings.isEmpty()) {
      return Optional.empty();
    }
    var firstBooked = bookings.stream().map(ReviewBooking::day).min(Comparator.naturalOrder()).orElseThrow();
    var lastBooked = bookings.stream().map(ReviewBooking::day).max(Comparator.naturalOrder()).orElseThrow();
    var bridgeDays = bridgeDaysOf(year, publicHolidays).stream()
        .filter(day -> !day.isAfter(today) && !day.isBefore(firstBooked) && !day.isAfter(lastBooked))
        .toList();
    if (bridgeDays.isEmpty()) {
      return Optional.empty();
    }
    var bookedDays = new TreeSet<LocalDate>();
    bookings.forEach(booking -> bookedDays.add(booking.day()));
    var vacationDays = new TreeSet<LocalDate>();
    regularVacation(bookings, isVacationOrder, isSpecialLeave).forEach(booking -> vacationDays.add(booking.day()));
    long bridged = bridgeDays.stream().filter(day -> vacationDays.contains(day) || !bookedDays.contains(day)).count();
    if (bridged == 0) {
      return Optional.empty();
    }
    return Optional.of(ReviewCard.of(BRIDGE_DAYS, List.of(bridged, bridgeDays.size()), List.of(bridged, bridgeDays.size())));
  }

  /** The bridge days of the year, in order. */
  static List<LocalDate> bridgeDaysOf(int year, Set<LocalDate> publicHolidays) {
    var days = new ArrayList<LocalDate>();
    for (var day = LocalDate.of(year, 1, 1); day.getYear() == year; day = day.plusDays(1)) {
      if (!DateUtils.isWeekday(day) || publicHolidays.contains(day)) {
        continue;
      }
      var before = day.minusDays(1);
      var after = day.plusDays(1);
      boolean freeBefore = !DateUtils.isWeekday(before) || publicHolidays.contains(before);
      boolean freeAfter = !DateUtils.isWeekday(after) || publicHolidays.contains(after);
      boolean holidayNextDoor = publicHolidays.contains(before) || publicHolidays.contains(after);
      if (freeBefore && freeAfter && holidayNextDoor) {
        days.add(day);
      }
    }
    return days;
  }

  /** What everybody booked together in the year, as one card for everyone - sums only, no person. */
  static Optional<ReviewCard> company(CompanyBookingFigures figures) {
    if (figures == null || figures.bookings() == 0) {
      return Optional.empty();
    }
    double novels = Math.round(figures.descriptionChars() / (double) NOVEL_CHARS * 10) / 10.0;
    return Optional.of(ReviewCard.of(COMPANY, List.of(figures.bookings()),
        List.of(figures.persons(), figures.orders(), figures.descriptionChars(), novels)));
  }

  /** The bookings of the regular vacation on a contract with a daily working time, which is what counts in days. */
  private static List<ReviewBooking> regularVacation(List<ReviewBooking> bookings, LongPredicate isVacationOrder,
      LongPredicate isSpecialLeave) {
    return bookings.stream()
        .filter(booking -> isVacationOrder.test(booking.customerorderId()) && !isSpecialLeave.test(booking.suborderId())
            && booking.dailyWorkingTime() != null && !booking.dailyWorkingTime().isZero())
        .toList();
  }

  private static LocalDate nextWorkingDay(LocalDate day, Set<LocalDate> publicHolidays) {
    var next = day.plusDays(1);
    while (!DateUtils.isWeekday(next) || publicHolidays.contains(next)) {
      next = next.plusDays(1);
    }
    return next;
  }

  /** „Kennung - Kurzbeschreibung“, as every select names an order. */
  static String orderLabel(ReviewBooking booking) {
    var description = booking.customerorderDescription();
    return description == null || description.isBlank() ? booking.customerorderSign()
        : booking.customerorderSign() + " - " + description.strip();
  }

  /** The description of the booking, or that of its order where the booking has none; cut when long. */
  static String quote(ReviewBooking booking) {
    var text = booking.taskdescription() == null || booking.taskdescription().isBlank()
        ? booking.customerorderDescription() : booking.taskdescription();
    text = text == null ? "" : text.strip();
    return text.length() <= QUOTE_LENGTH ? text : text.substring(0, QUOTE_LENGTH - 1).stripTrailing() + "…";
  }

  private static String usualSpelling(Map<String, Long> spellings) {
    return spellings.entrySet().stream()
        .min(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
        .map(Map.Entry::getKey).orElseThrow();
  }

  /** Bookings on standard orders, by day: what tells about work. */
  static List<ReviewBooking> standard(List<ReviewBooking> bookings) {
    return bookings.stream().filter(ReviewBooking::isStandard).sorted(Comparator.comparing(ReviewBooking::day)).toList();
  }
}

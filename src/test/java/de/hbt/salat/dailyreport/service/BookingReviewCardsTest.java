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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.dailyreport.domain.CompanyBookingFigures;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import de.hbt.salat.order.domain.OrderType;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** The cards of the year review from the bookings (#1626), each computed from a handful of records. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class BookingReviewCardsTest {

  private static final long VACATION_ORDER = 9L;
  private static final long SPECIAL_LEAVE = 91L;
  private static final Duration EIGHT_HOURS = Duration.ofHours(8);

  @Nested
  class First_booking {

    @Test
    void names_the_first_day_the_order_and_the_description() {
      var cards = BookingReviewCards.firstBooking(List.of(
          booking("2026-01-07", 1, "ABC-12", 10, "Review"),
          booking("2026-01-05", 2, "DEF-1", 20, "Kickoff mit dem Team")));

      assertThat(cards).get().extracting(ReviewCard::definition, ReviewCard::headlineArgs, ReviewCard::textArgs)
          .containsExactly(FIRST_BOOKING, List.of(LocalDate.parse("2026-01-05")),
              List.of("DEF-1 - Auftrag DEF-1", "Kickoff mit dem Team"));
    }

    @Test
    void quotes_the_order_where_the_booking_has_no_description_and_cuts_a_long_one() {
      assertThat(BookingReviewCards.quote(booking("2026-01-05", 1, "ABC-12", 10, "  "))).isEqualTo("Auftrag ABC-12");
      var quote = BookingReviewCards.quote(booking("2026-01-05", 1, "ABC-12", 10, "x".repeat(200)));
      assertThat(quote).hasSize(BookingReviewCards.QUOTE_LENGTH).endsWith("…");
    }

    @Test
    void is_absent_without_a_booking() {
      assertThat(BookingReviewCards.firstBooking(List.of())).isEmpty();
    }
  }

  @Nested
  class Top_orders {

    @Test
    void counts_bookings_not_hours_and_lists_the_top_three_with_their_share() {
      var bookings = List.of(
          booking("2026-02-02", 1, "ABC-12", 10, "a"), booking("2026-02-03", 1, "ABC-12", 10, "b"),
          booking("2026-02-04", 1, "ABC-12", 11, "c"),
          booking("2026-02-02", 2, "DEF-1", 20, "d", Duration.ofHours(40)),
          booking("2026-02-02", 3, "GHI-7", 30, "e"), booking("2026-02-05", 3, "GHI-7", 30, "f"),
          booking("2026-02-02", 4, "JKL-3", 40, "g"));

      var card = BookingReviewCards.topOrders(bookings).orElseThrow();

      assertThat(card.definition()).isEqualTo(TOP_ORDERS);
      assertThat(card.headlineArgs()).containsExactly("ABC-12");
      assertThat(card.textArgs()).containsExactly(3L, 43L);
      assertThat(card.items()).extracting(ReviewCard.Item::label, ReviewCard.Item::detail, ReviewCard.Item::value)
          .containsExactly(tuple("ABC-12 - Auftrag ABC-12", "Kunde 1", "3"), tuple("GHI-7 - Auftrag GHI-7", "Kunde 3", "2"),
              tuple("DEF-1 - Auftrag DEF-1", "Kunde 2", "1"));
    }
  }

  @Test
  void variety_counts_distinct_suborders_orders_and_customers_but_not_the_company_itself() {
    var bookings = List.of(
        booking("2026-02-02", 1, "ABC-12", 10, "a"), booking("2026-02-03", 1, "ABC-12", 10, "b"),
        booking("2026-02-04", 1, "ABC-12", 11, "c"), booking("2026-02-02", 2, "DEF-1", 20, "d"),
        booking("2026-02-05", 3, "INTERN", 30, "e"));

    var card = BookingReviewCards.variety(bookings, customerId -> customerId == 3).orElseThrow();

    assertThat(card.definition()).isEqualTo(VARIETY);
    assertThat(card.headlineArgs()).containsExactly(4L);
    assertThat(card.textArgs()).containsExactly(3L, 2L);
  }

  @Nested
  class Word_of_the_year {

    @Test
    void is_the_most_frequent_word_that_is_not_a_stopword_in_its_usual_spelling() {
      var card = BookingReviewCards.wordOfYear(List.of(
          booking("2026-02-02", 1, "ABC-12", 10, "Review der Buchungen mit dem Team"),
          booking("2026-02-03", 1, "ABC-12", 10, "review ABC-12 und Deployment"),
          booking("2026-02-04", 1, "ABC-12", 10, "Review: Deployment der neuen Version"),
          booking("2026-02-05", 1, "ABC-12", 10, "Deployment Review"))).orElseThrow();

      assertThat(card.definition()).isEqualTo(WORD_OF_YEAR);
      assertThat(card.headlineArgs()).containsExactly("Review");
      assertThat(card.textArgs()).containsExactly(4L, 36, "Deployment", 10);
      assertThat(card.items()).extracting(ReviewCard.Item::label, ReviewCard.Item::detail)
          .containsExactly(tuple("„Review: Deployment der neuen Version“", "04.02.2026 · ABC-12 - Auftrag ABC-12"));
    }

    @Test
    void needs_a_word_used_three_times_and_ignores_ticket_keys() {
      assertThat(BookingReviewCards.wordOfYear(List.of(
          booking("2026-02-02", 1, "ABC-12", 10, "ABC-12 ABC-12 ABC-12 Review"),
          booking("2026-02-03", 1, "ABC-12", 10, "Review")))).isEmpty();
    }
  }

  @Test
  void tickets_counts_distinct_references_and_lists_the_most_frequent_with_their_titles() {
    var titles = Map.of("ABC-12", "Login repariert", "DEF-1", "Release vorbereiten");

    var card = BookingReviewCards.tickets(List.of("abc-12", "ABC-13", "abc-12", "DEF-1"), titles).orElseThrow();

    assertThat(card.definition()).isEqualTo(TICKETS);
    assertThat(card.headlineArgs()).containsExactly(3);
    assertThat(card.items()).extracting(ReviewCard.Item::label, ReviewCard.Item::detail, ReviewCard.Item::value)
        .containsExactly(tuple("abc-12", "Login repariert", "2"), tuple("ABC-13", null, "1"),
            tuple("DEF-1", "Release vorbereiten", "1"));
    assertThat(BookingReviewCards.tickets(List.of(), titles)).isEmpty();
  }

  @Nested
  class Same_day {

    @Test
    void shares_the_booked_days_entered_on_their_day_and_finds_the_longest_run_over_booked_days() {
      var bookings = List.of(
          entered("2026-03-02", "2026-03-02"), entered("2026-03-02", "2026-03-06"),
          entered("2026-03-03", "2026-03-03"),
          entered("2026-03-04", "2026-03-06"),
          entered("2026-03-10", "2026-03-10"), entered("2026-03-11", "2026-03-11"), entered("2026-03-12", "2026-03-12"));

      var card = BookingReviewCards.sameDay(bookings).orElseThrow();

      assertThat(card.definition()).isEqualTo(SAME_DAY);
      assertThat(card.headlineArgs()).containsExactly(83L);
      assertThat(card.textArgs()).containsExactly(5, 3);
    }

    private ReviewBooking entered(String day, String created) {
      return new ReviewBooking(LocalDate.parse(day), LocalDate.parse(created).atTime(17, 0), Duration.ofHours(2),
          1, "ABC-12", "Auftrag", 1, "Kunde 1", 10, null, "", EIGHT_HOURS);
    }
  }

  @Nested
  class Vacation {

    private final Set<LocalDate> holidays = Set.of(LocalDate.parse("2026-05-01"));

    @Test
    void counts_days_of_the_contract_and_bridges_weekends_and_holidays_in_the_longest_run() {
      var bookings = List.of(
          vacation("2026-04-29", EIGHT_HOURS, VACATION_ORDER, 90),
          vacation("2026-04-30", EIGHT_HOURS, VACATION_ORDER, 90),
          // 1 May is a holiday, 2 and 3 May a weekend
          vacation("2026-05-04", EIGHT_HOURS, VACATION_ORDER, 90),
          vacation("2026-05-05", Duration.ofHours(4), VACATION_ORDER, 90),
          vacation("2026-08-10", EIGHT_HOURS, VACATION_ORDER, 90),
          vacation("2026-08-11", EIGHT_HOURS, VACATION_ORDER, 90),
          vacation("2026-09-01", EIGHT_HOURS, VACATION_ORDER, SPECIAL_LEAVE),
          booking("2026-02-02", 1, "ABC-12", 10, "work"));

      var card = BookingReviewCards.vacation(bookings, id -> id == VACATION_ORDER, id -> id == SPECIAL_LEAVE, holidays)
          .orElseThrow();

      assertThat(card.definition()).isEqualTo(VACATION);
      assertThat(card.headlineArgs()).containsExactly(5.5);
      assertThat(card.textArgs()).containsExactly(4, LocalDate.parse("2026-04-29"));
    }

    @Test
    void is_absent_without_regular_vacation_or_without_a_daily_working_time() {
      assertThat(BookingReviewCards.vacation(List.of(vacation("2026-09-01", EIGHT_HOURS, VACATION_ORDER, SPECIAL_LEAVE)),
          id -> id == VACATION_ORDER, id -> id == SPECIAL_LEAVE, holidays)).isEmpty();
      var freelancer = new ReviewBooking(LocalDate.parse("2026-09-01"), null, EIGHT_HOURS, VACATION_ORDER, "URLAUB",
          "Urlaub", 1, "HBT", 90, OrderType.KRANK_URLAUB_ABWESEND, "", Duration.ZERO);
      assertThat(BookingReviewCards.vacation(List.of(freelancer), id -> id == VACATION_ORDER, id -> false, holidays))
          .isEmpty();
    }

    @Test
    void bridge_days_are_working_days_between_a_holiday_and_another_free_day() {
      // 2026: 1 May is a Friday (no bridge day), Ascension on 14 May makes the 15th one, 3 October is a Saturday;
      // the days between Christmas and New Year have a working day next to them and are no bridge days
      assertThat(BookingReviewCards.bridgeDaysOf(2026, holidays2026()))
          .containsExactly(LocalDate.parse("2026-05-15"), LocalDate.parse("2026-06-05"));
    }

    @Test
    void a_bridge_day_is_bridged_with_vacation_or_without_any_booking_but_not_with_sick_leave_or_work() {
      var sick = new ReviewBooking(LocalDate.parse("2026-06-05"), null, EIGHT_HOURS, 8, "KRANK", "Krank", 1, "HBT",
          80, OrderType.KRANK_URLAUB_ABWESEND, "", EIGHT_HOURS);
      var bookings = List.of(booking("2026-01-05", 1, "ABC-12", 10, "work"),
          vacation("2026-05-15", EIGHT_HOURS, VACATION_ORDER, 90), sick, booking("2026-12-01", 1, "ABC-12", 10, "work"));

      var card = BookingReviewCards.bridgeDays(bookings, id -> id == VACATION_ORDER, id -> id == SPECIAL_LEAVE,
          holidays2026(), 2026, LocalDate.parse("2026-12-18")).orElseThrow();
      assertThat(card.definition()).isEqualTo(BRIDGE_DAYS);
      assertThat(card.headlineArgs()).containsExactly(1L, 2);

      var nothingBooked = List.of(booking("2026-01-05", 1, "ABC-12", 10, "work"), booking("2026-12-01", 1, "ABC-12", 10, "work"));
      assertThat(BookingReviewCards.bridgeDays(nothingBooked, id -> false, id -> false, holidays2026(), 2026,
          LocalDate.parse("2026-12-18")).orElseThrow().headlineArgs()).containsExactly(2L, 2);
    }

    @Test
    void bridge_days_outside_the_booked_span_or_after_today_do_not_count() {
      var bookings = List.of(booking("2026-05-20", 1, "ABC-12", 10, "work"), booking("2026-12-01", 1, "ABC-12", 10, "work"));

      assertThat(BookingReviewCards.bridgeDays(bookings, id -> false, id -> false, holidays2026(), 2026,
          LocalDate.parse("2026-12-18")).orElseThrow().headlineArgs()).containsExactly(1L, 1);
      assertThat(BookingReviewCards.bridgeDays(bookings, id -> false, id -> false, holidays2026(), 2026,
          LocalDate.parse("2026-06-01"))).isEmpty();
    }

    private Set<LocalDate> holidays2026() {
      return Set.of(LocalDate.parse("2026-05-01"), LocalDate.parse("2026-05-14"), LocalDate.parse("2026-05-25"),
          LocalDate.parse("2026-06-04"), LocalDate.parse("2026-10-03"), LocalDate.parse("2026-12-24"),
          LocalDate.parse("2026-12-25"), LocalDate.parse("2026-12-31"));
    }

    private ReviewBooking vacation(String day, Duration duration, long customerorderId, long suborderId) {
      return new ReviewBooking(LocalDate.parse(day), null, duration, customerorderId, "URLAUB", "Urlaub", 1, "HBT",
          suborderId, OrderType.KRANK_URLAUB_ABWESEND, "", EIGHT_HOURS);
    }
  }

  @Test
  void the_company_card_carries_the_sums_and_the_novels_and_is_absent_without_a_booking() {
    var card = BookingReviewCards.company(new CompanyBookingFigures(48_210, 74, 310, 2_250_000)).orElseThrow();

    assertThat(card.definition()).isEqualTo(COMPANY);
    assertThat(card.headlineArgs()).containsExactly(48_210L);
    assertThat(card.textArgs()).containsExactly(74L, 310L, 2_250_000L, 5.0);
    assertThat(BookingReviewCards.company(new CompanyBookingFigures(0, 0, 0, 0))).isEmpty();
    assertThat(BookingReviewCards.company(null)).isEmpty();
  }

  @Test
  void standard_keeps_only_bookings_on_standard_orders_by_day() {
    var absence = new ReviewBooking(LocalDate.parse("2026-01-02"), null, EIGHT_HOURS, VACATION_ORDER, "URLAUB",
        "Urlaub", 1, "HBT", 90, OrderType.KRANK_URLAUB_ABWESEND, "", EIGHT_HOURS);
    var standby = new ReviewBooking(LocalDate.parse("2026-01-03"), null, EIGHT_HOURS, 5, "RB", "Bereitschaft", 1,
        "HBT", 50, OrderType.BEREITSCHAFT, "", EIGHT_HOURS);
    var work = booking("2026-01-04", 1, "ABC-12", 10, "work");
    var explicitStandard = new ReviewBooking(LocalDate.parse("2026-01-01"), null, EIGHT_HOURS, 1, "ABC-12",
        "Auftrag ABC-12", 1, "Kunde 1", 10, OrderType.STANDARD, "", EIGHT_HOURS);

    assertThat(BookingReviewCards.standard(List.of(absence, standby, work, explicitStandard)))
        .containsExactly(explicitStandard, work);
  }

  private static ReviewBooking booking(String day, long customerorderId, String sign, long suborderId, String description) {
    return booking(day, customerorderId, sign, suborderId, description, Duration.ofHours(1));
  }

  private static ReviewBooking booking(String day, long customerorderId, String sign, long suborderId, String description,
      Duration duration) {
    return new ReviewBooking(LocalDate.parse(day), LocalDateTime.parse(day + "T09:00"), duration, customerorderId, sign,
        "Auftrag " + sign, customerorderId, "Kunde " + customerorderId, suborderId, null, description, EIGHT_HOURS);
  }
}

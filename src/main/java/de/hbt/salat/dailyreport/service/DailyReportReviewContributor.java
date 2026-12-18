package de.hbt.salat.dailyreport.service;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.order.service.SpecialOrders;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The cards of the year review that the bookings tell (#1626), computed by {@link BookingReviewCards}
 * from one query over the year. Nothing about hours, overtime or sick days (ADR-0043): the cards count
 * bookings, days, orders, words and tickets, and the vacation taken.
 */
@Component
@RequiredArgsConstructor
public class DailyReportReviewContributor implements ReviewContributor {

  public static final ReviewCardDefinition FIRST_BOOKING = new ReviewCardDefinition("first-booking", 10, "rocket", "azure");
  public static final ReviewCardDefinition TOP_ORDERS = new ReviewCardDefinition("top-orders", 20, "trophy", "orange");
  public static final ReviewCardDefinition VARIETY = new ReviewCardDefinition("variety", 30, "layout-grid", "teal");
  public static final ReviewCardDefinition WORD_OF_YEAR = new ReviewCardDefinition("word-of-year", 40, "quote", "purple");
  public static final ReviewCardDefinition TICKETS = new ReviewCardDefinition("tickets", 50, "ticket", "indigo");
  public static final ReviewCardDefinition SAME_DAY = new ReviewCardDefinition("same-day", 60, "bolt", "green");
  public static final ReviewCardDefinition VACATION = new ReviewCardDefinition("vacation", 70, "beach", "cyan");

  private final BookingReviewService bookingReviewService;
  private final SpecialOrders specialOrders;

  @Override
  public List<ReviewCard> cards(ReviewPerson person, int year) {
    var bookings = bookingReviewService.getBookingsOfYear(person.employeeId(), year);
    if (bookings.isEmpty()) {
      return List.of();
    }
    var standard = BookingReviewCards.standard(bookings);
    var references = standard.isEmpty() ? List.<String>of()
        : bookingReviewService.getTicketReferencesOfYear(person.employeeId(), year);
    return List.of(
            BookingReviewCards.firstBooking(standard),
            BookingReviewCards.topOrders(standard),
            BookingReviewCards.variety(standard),
            BookingReviewCards.wordOfYear(standard),
            BookingReviewCards.tickets(references),
            BookingReviewCards.sameDay(standard),
            BookingReviewCards.vacation(bookings, specialOrders::isVacationOrder, specialOrders::isVacationDoNotCalculate,
                bookingReviewService.getPublicHolidaysOfYear(year)))
        .stream().flatMap(Optional::stream).toList();
  }
}

package de.hbt.salat.dailyreport.service;

import static java.util.Comparator.comparing;
import static java.util.Comparator.nullsFirst;
import static java.util.Comparator.reverseOrder;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.common.util.ClockProvider;
import de.hbt.salat.customer.service.OwnCompany;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import de.hbt.salat.jira.domain.JiraTicketInfo;
import de.hbt.salat.jira.service.JiraTicketService;
import de.hbt.salat.order.service.SpecialOrders;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The cards of the year review that the bookings tell (#1626), computed by {@link BookingReviewCards}
 * from one query over the year. Nothing about hours, overtime or sick days (ADR-0043): the cards count
 * bookings, days, orders, words and tickets, the vacation taken and the bridge days bridged; the
 * company card sums what everybody booked together. The titles of the tickets come
 * from the replicated tickets of the orders booked on, as the ticket filter of the booking list reads
 * them.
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
  public static final ReviewCardDefinition BRIDGE_DAYS = new ReviewCardDefinition("bridge-days", 75, "building-bridge", "lime");
  public static final ReviewCardDefinition COMPANY = new ReviewCardDefinition("company", 95, "users-group", "yellow");

  private final BookingReviewService bookingReviewService;
  private final SpecialOrders specialOrders;
  private final JiraTicketService jiraTicketService;
  private final OwnCompany ownCompany;

  @Override
  public List<ReviewCard> cards(ReviewPerson person, int year) {
    var bookings = bookingReviewService.getBookingsOfYear(person.employeeId(), year);
    if (bookings.isEmpty()) {
      return List.of();
    }
    var standard = BookingReviewCards.standard(bookings);
    var holidays = bookingReviewService.getPublicHolidaysOfYear(year);
    var references = standard.isEmpty() ? List.<String>of()
        : bookingReviewService.getTicketReferencesOfYear(person.employeeId(), year);
    return List.of(
            BookingReviewCards.firstBooking(standard),
            BookingReviewCards.topOrders(standard),
            BookingReviewCards.variety(standard, ownCompany::isOwnCustomer),
            BookingReviewCards.wordOfYear(standard),
            BookingReviewCards.tickets(references, references.isEmpty() ? Map.of() : ticketTitles(standard)),
            BookingReviewCards.sameDay(standard),
            BookingReviewCards.vacation(bookings, specialOrders::isVacationOrder, specialOrders::isVacationDoNotCalculate,
                holidays),
            BookingReviewCards.bridgeDays(bookings, specialOrders::isVacationOrder, specialOrders::isVacationDoNotCalculate,
                holidays, year, ClockProvider.today()),
            BookingReviewCards.company(bookingReviewService.getCompanyFiguresOfYear(year)))
        .stream().flatMap(Optional::stream).toList();
  }

  /**
   * The title of every ticket replicated under the orders booked on, by key in upper case. The same
   * key may be kept under several scopes; the most recently updated entry counts, as the suggestions
   * of the booking form decide it.
   */
  private Map<String, String> ticketTitles(List<ReviewBooking> standard) {
    var customerorderIds = standard.stream().map(ReviewBooking::customerorderId).distinct().toList();
    var suborderIds = standard.stream().map(ReviewBooking::suborderId).distinct().toList();
    var titles = new HashMap<String, String>();
    jiraTicketService.getTickets(customerorderIds, suborderIds).stream()
        .filter(ticket -> ticket.key() != null && ticket.summary() != null)
        .sorted(comparing(JiraTicketInfo::updatedTs, nullsFirst(LocalDateTime::compareTo)))
        .forEach(ticket -> titles.put(ticket.key().trim().toUpperCase(Locale.ROOT), ticket.summary()));
    return titles;
  }
}

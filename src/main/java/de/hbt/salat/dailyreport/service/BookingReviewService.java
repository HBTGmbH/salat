package de.hbt.salat.dailyreport.service;

import static de.hbt.salat.common.exception.ErrorCode.AA_NOT_ATHORIZED;

import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.dailyreport.domain.CompanyBookingFigures;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import de.hbt.salat.dailyreport.persistence.TimereportRepository;
import de.hbt.salat.employee.domain.AuthorizedEmployee;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the year review reads of a person's bookings (#1626): the bookings of the year as plain values,
 * their ticket references, and the public holidays the vacation card bridges. The own, or anybody's
 * for a manager - the rule of {@link TrainingAchievementService}.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
@Authorized
public class BookingReviewService {

  private final TimereportRepository timereportRepository;
  private final PublicholidayService publicholidayService;
  private final AuthorizedUser authorizedUser;
  private final AuthorizedEmployee authorizedEmployee;

  public List<ReviewBooking> getBookingsOfYear(long employeeId, int year) {
    requireOwnOrManager(employeeId);
    return timereportRepository.findReviewBookingsOfEmployeeBetween(employeeId, firstDay(year), lastDay(year));
  }

  public List<String> getTicketReferencesOfYear(long employeeId, int year) {
    requireOwnOrManager(employeeId);
    return timereportRepository.findTicketReferencesOfEmployeeBetween(employeeId, firstDay(year), lastDay(year));
  }

  /**
   * What everybody booked together in the year: sums over all people, with no hours and nothing
   * that points at a person, so every login may read them - the card is the same for everyone.
   */
  public CompanyBookingFigures getCompanyFiguresOfYear(int year) {
    return timereportRepository.getCompanyBookingFiguresBetween(firstDay(year), lastDay(year));
  }

  public Set<LocalDate> getPublicHolidaysOfYear(int year) {
    return publicholidayService.getPublicHolidayDatesBetween(firstDay(year), lastDay(year));
  }

  private void requireOwnOrManager(long employeeId) {
    if (!authorizedUser.isManager() && !Objects.equals(authorizedEmployee.getEmployeeId(), employeeId)) {
      throw new AuthorizationException(AA_NOT_ATHORIZED);
    }
  }

  private static LocalDate firstDay(int year) {
    return LocalDate.of(year, 1, 1);
  }

  private static LocalDate lastDay(int year) {
    return LocalDate.of(year, 12, 31);
  }
}

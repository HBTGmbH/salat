package de.hbt.salat.review.service;

import static de.hbt.salat.review.service.ReviewNotificationKinds.REVIEW_AVAILABLE;

import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.employee.domain.AuthorizedEmployee;
import de.hbt.salat.employee.domain.EmployeeLogin;
import de.hbt.salat.employee.service.EmployeeService;
import de.hbt.salat.employee.service.EmployeecontractService;
import de.hbt.salat.notification.domain.NotificationMessage;
import de.hbt.salat.notification.service.NotificationService;
import de.hbt.salat.review.domain.ReviewPreferences;
import de.hbt.salat.settings.service.UserPreferenceService;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells people that their year review is there (#1626), the way a new achievement is told: a popup
 * with the next page, an entry in the bell, a mail where the person wants one. Each once per person
 * and year, remembered in the person's preferences - on the second device the popup does not come
 * again, and a person employed later is notified on the first run after joining.
 *
 * <p>Restricted logins and the technical administrator get no review and so no announcement.
 */
@Slf4j
@Service
@Transactional
@RequiredArgsConstructor
@Authorized
public class ReviewNotificationService {

  static final String REVIEW_URL = "/review/";
  /** Notifications are rendered in German whatever the reader's language (NotificationViewHelper). */
  private static final Locale NOTIFICATION_LOCALE = Locale.GERMAN;

  private final ReviewAvailability availability;
  private final UserPreferenceService userPreferenceService;
  private final EmployeecontractService employeecontractService;
  private final EmployeeService employeeService;
  private final NotificationService notificationService;
  private final MessageSource messageSource;
  private final AuthorizedUser authorizedUser;
  private final AuthorizedEmployee authorizedEmployee;

  /**
   * Notifies everybody employed on the day who has not been told about the current review yet.
   *
   * @return how many people were notified
   */
  @Authorized(requiresManager = true)
  public int notifyAvailable(LocalDate today) {
    var year = availability.currentYear(today);
    if (year.isEmpty()) {
      return 0;
    }
    var logins = employeeService.getLoginsOfEmployees(employeecontractService.getEmployeeIdsEmployedOn(today)).stream()
        .filter(login -> !login.isRestricted() && !login.isAdministrator())
        .toList();
    int notified = 0;
    for (var login : logins) {
      var preferences = preferencesOf(login);
      if (preferences.wasNotified(year.get())) {
        continue;
      }
      notificationService.emitNotification(REVIEW_AVAILABLE, List.of(login.salatUserId()), message(year.get()));
      userPreferenceService.saveModuleSettings(login.salatUserId(), ReviewPreferences.MODULE_KEY,
          preferences.withNotified(year.get()).toMap());
      notified++;
    }
    log.info("Announced the year review {} to {} person(s)", year.get(), notified);
    return notified;
  }

  /**
   * The year whose popup the person - the logged-in one - has not seen yet, if the review is shown on
   * the day. Nothing while somebody acts as another person: the review is the other person's.
   */
  @Transactional(readOnly = true)
  public Optional<Integer> getUnseenYearForCurrentPerson(LocalDate today) {
    if (authorizedUser.getImpersonateLoginSign() != null || authorizedUser.isRestricted()
        || authorizedEmployee.getEmployeeId() == null) {
      return Optional.empty();
    }
    return availability.currentYear(today)
        .filter(year -> !ReviewPreferences.from(userPreferenceService.getModuleSettings(ReviewPreferences.MODULE_KEY))
            .hasSeen(year));
  }

  /** The popup was closed, or the review opened: the year counts as seen. */
  public void markSeenForCurrentPerson(int year) {
    if (authorizedUser.getImpersonateLoginSign() != null || authorizedEmployee.getEmployeeId() == null) {
      return;
    }
    var preferences = ReviewPreferences.from(userPreferenceService.getModuleSettings(ReviewPreferences.MODULE_KEY));
    if (!preferences.hasSeen(year)) {
      userPreferenceService.saveModuleSettings(ReviewPreferences.MODULE_KEY, preferences.withSeen(year).toMap());
    }
  }

  private ReviewPreferences preferencesOf(EmployeeLogin login) {
    return ReviewPreferences.from(userPreferenceService.getModuleSettings(login.salatUserId(), ReviewPreferences.MODULE_KEY));
  }

  private NotificationMessage message(int year) {
    return NotificationMessage.builder()
        .titleKey("main.review.notification.title").titleParams(List.of(String.valueOf(year)))
        .descriptionKey("main.review.notification.description")
        .actionUrl(REVIEW_URL + year)
        .actionLabel(messageSource.getMessage("main.review.notification.action", null, NOTIFICATION_LOCALE))
        .build();
  }
}

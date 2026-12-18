package de.hbt.salat.review.service;

import static de.hbt.salat.review.service.ReviewNotificationKinds.REVIEW_AVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.common.SalatProperties;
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
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.MessageSource;

/** The review announces itself once per person and year, like an achievement (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewNotificationServiceTest {

  private static final LocalDate DAY = LocalDate.parse("2026-12-18");

  private final UserPreferenceService preferences = mock(UserPreferenceService.class);
  private final EmployeecontractService contracts = mock(EmployeecontractService.class);
  private final EmployeeService employees = mock(EmployeeService.class);
  private final NotificationService notifications = mock(NotificationService.class);
  private final MessageSource messages = mock(MessageSource.class);
  private final AuthorizedUser authorizedUser = mock(AuthorizedUser.class);
  private final AuthorizedEmployee authorizedEmployee = mock(AuthorizedEmployee.class);

  @Test
  void everybody_employed_on_the_day_is_notified_once_restricted_and_administrator_left_out() {
    var service = service(DAY);
    when(contracts.getEmployeeIdsEmployedOn(DAY)).thenReturn(Set.of(1L, 2L, 3L, 4L));
    when(employees.getLoginsOfEmployees(Set.of(1L, 2L, 3L, 4L))).thenReturn(List.of(
        new EmployeeLogin(1, 10, "ma"), new EmployeeLogin(2, 20, "restricted"), new EmployeeLogin(3, 30, "adm"),
        new EmployeeLogin(4, 40, "pv")));
    when(preferences.getModuleSettings(anyLong(), anyString())).thenReturn(Map.of());
    when(preferences.getModuleSettings(40L, ReviewPreferences.MODULE_KEY)).thenReturn(Map.of("notifiedYears", List.of(2026)));
    when(messages.getMessage(eq("main.review.notification.action"), any(), any())).thenReturn("Rückblick öffnen");

    assertThat(service.notifyAvailable(DAY)).isEqualTo(1);

    var message = ArgumentCaptor.forClass(NotificationMessage.class);
    verify(notifications).emitNotification(eq(REVIEW_AVAILABLE), eq(List.of(10L)), message.capture());
    assertThat(message.getValue().titleParams()).containsExactly("2026");
    assertThat(message.getValue().actionUrl()).isEqualTo("/review/2026");
    verify(preferences).saveModuleSettings(10L, ReviewPreferences.MODULE_KEY, Map.of("notifiedYears", List.of(2026)));
    verify(preferences, never()).saveModuleSettings(eq(40L), anyString(), any());
  }

  @Test
  void before_the_day_nobody_is_notified() {
    assertThat(service(DAY).notifyAvailable(DAY.minusDays(1))).isZero();

    verifyNoInteractions(contracts, employees, notifications);
  }

  @Test
  void the_popup_announces_the_year_until_it_is_seen_and_never_while_acting_as_somebody_else() {
    var service = service(DAY);
    when(authorizedEmployee.getEmployeeId()).thenReturn(7L);
    when(preferences.getModuleSettings(ReviewPreferences.MODULE_KEY)).thenReturn(Map.of());

    assertThat(service.getUnseenYearForCurrentPerson(DAY)).contains(2026);
    assertThat(service.getUnseenYearForCurrentPerson(DAY.minusDays(1))).isEmpty();

    service.markSeenForCurrentPerson(2026);
    verify(preferences).saveModuleSettings(ReviewPreferences.MODULE_KEY, Map.of("seenYears", List.of(2026)));

    when(preferences.getModuleSettings(ReviewPreferences.MODULE_KEY)).thenReturn(Map.of("seenYears", List.of(2026L)));
    assertThat(service.getUnseenYearForCurrentPerson(DAY)).isEmpty();

    when(preferences.getModuleSettings(ReviewPreferences.MODULE_KEY)).thenReturn(Map.of());
    when(authorizedUser.getImpersonateLoginSign()).thenReturn("xx");
    assertThat(service.getUnseenYearForCurrentPerson(DAY)).isEmpty();
  }

  private ReviewNotificationService service(LocalDate availableFrom) {
    var properties = new SalatProperties();
    properties.getReview().setYear(2026);
    properties.getReview().setAvailableFrom(availableFrom);
    return new ReviewNotificationService(new ReviewAvailability(properties), preferences, contracts, employees,
        notifications, messages, authorizedUser, authorizedEmployee);
  }
}

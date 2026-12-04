package de.hbt.salat.reporting.service;

import static de.hbt.salat.testutils.ReferenceTestUtils.salatUserWithId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.context.ApplicationEventPublisher;
import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.reporting.auth.ReportAuthorization;
import de.hbt.salat.reporting.domain.ReportDefinition;
import de.hbt.salat.reporting.domain.ReportParameter;
import de.hbt.salat.reporting.domain.ReportResult.ErrorInfo;
import de.hbt.salat.reporting.domain.ScheduledReportExecutionHistory;
import de.hbt.salat.reporting.domain.ScheduledReportJob;
import de.hbt.salat.reporting.persistence.ScheduledReportExecutionHistoryRepository;
import de.hbt.salat.reporting.persistence.ScheduledReportJobRepository;
import de.hbt.salat.reporting.persistence.OwnerReferences;

/**
 * A scheduled job belongs to the login it was created under, by the id of that login (#1330).
 * Whoever is not a manager sees, changes and deletes only their own.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayNameGeneration(ReplaceUnderscores.class)
class ScheduledReportJobServiceTest {

  private static final long OWNER = 5L;

  @Mock
  private ScheduledReportJobRepository scheduledReportJobRepository;
  @Mock
  private ReportEmailService reportEmailService;
  @Mock
  private ScheduledReportExecutionHistoryRepository historyRepository;
  @Mock
  private ApplicationEventPublisher applicationEventPublisher;
  @Mock
  private AuthorizedUser authorizedUser;
  @Mock
  private ReportAuthorization reportAuthorization;
  @Mock
  private OwnerReferences ownerReferences;

  @InjectMocks
  private ScheduledReportJobService scheduledReportJobService;

  @Test
  void a_people_lead_sees_the_jobs_of_their_login() {
    when(authorizedUser.getEffectiveUserId()).thenReturn(OWNER);
    var own = job(1L, OWNER);
    when(scheduledReportJobRepository.findByOwnerId(OWNER)).thenReturn(List.of(own));

    assertThat(scheduledReportJobService.getAllJobs()).containsExactly(own);
  }

  @Test
  void without_a_login_there_are_no_own_jobs() {
    when(authorizedUser.getEffectiveUserId()).thenReturn(null);

    assertThat(scheduledReportJobService.getAllJobs()).isEmpty();
  }

  @Test
  void a_new_job_belongs_to_the_login_it_is_created_under() {
    when(authorizedUser.getEffectiveUserId()).thenReturn(OWNER);
    when(ownerReferences.salatUser(OWNER)).thenReturn(salatUserWithId(OWNER));
    when(scheduledReportJobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var saved = scheduledReportJobService.createJob(new ScheduledReportJob());

    assertThat(saved.getOwnerUserId()).isEqualTo(OWNER);
  }

  @Test
  void the_owner_deletes_their_job() {
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job(1L, OWNER)));
    when(reportAuthorization.isOwnedByCurrentUser(OWNER)).thenReturn(true);

    scheduledReportJobService.deleteJob(1L);

    verify(scheduledReportJobRepository).deleteById(1L);
  }

  @Test
  void somebody_else_does_not_even_if_createdby_carries_their_login_name() {
    // a login name given out again must not inherit the job (#1330)
    var job = job(1L, OWNER);
    ReflectionTestUtils.setField(job, "createdby", "pl");
    when(authorizedUser.getEffectiveLoginSign()).thenReturn("pl");
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job));
    when(reportAuthorization.isOwnedByCurrentUser(OWNER)).thenReturn(false);

    assertThatThrownBy(() -> scheduledReportJobService.deleteJob(1L)).isInstanceOf(AuthorizationException.class);
    verify(scheduledReportJobRepository, never()).deleteById(any());
  }

  @Test
  void a_manager_deletes_any_job() {
    when(authorizedUser.isManager()).thenReturn(true);
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job(1L, null)));

    scheduledReportJobService.deleteJob(1L);

    verify(scheduledReportJobRepository).deleteById(1L);
  }

  /**
   * Ein Report, der als Fehler endet — etwa mit doppeltem Spaltennamen (#1570) —, ist ein
   * fehlgeschlagener Lauf in der Historie und keine Ausnahme im Scheduler.
   */
  @Test
  void a_failing_report_is_recorded_as_a_failed_run_without_an_exception() {
    var definition = new ReportDefinition();
    ReflectionTestUtils.setField(definition, "id", 7L);
    var job = job(1L, OWNER);
    job.setReportDefinition(definition);
    job.setRecipientEmails("person-a@example.org");
    var errorInfo = ErrorInfo.builder()
        .errorClass("DuplicateColumnName")
        .errorMessage("Mehrfach vorkommende Spaltennamen: id.")
        .build();
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job));
    when(reportEmailService.sendReportEmail(eq(7L), any(), any(), anyBoolean()))
        .thenReturn(new ReportEmailService.SendResult(0, false, true, errorInfo));

    var result = scheduledReportJobService.executeScheduledReportJobById(1L);

    assertThat(result).hasValueSatisfying(run -> {
      assertThat(run.error()).isTrue();
      assertThat(run.errorInfo()).isEqualTo(errorInfo);
    });
    var history = ArgumentCaptor.forClass(ScheduledReportExecutionHistory.class);
    verify(historyRepository).save(history.capture());
    assertThat(history.getValue().isSuccess()).isFalse();
    assertThat(history.getValue().getMessage()).isEqualTo("DuplicateColumnName:Mehrfach vorkommende Spaltennamen: id.");
  }

  /** The parameters are JSON typed into the job form, pretty-printed or not; the report gets them as stored (#1611). */
  @Test
  void the_parameters_typed_into_the_job_reach_the_report() {
    var definition = new ReportDefinition();
    ReflectionTestUtils.setField(definition, "id", 7L);
    var job = job(1L, OWNER);
    job.setReportDefinition(definition);
    job.setRecipientEmails("person-a@example.org");
    job.setReportParameters("""
        [
          {
            "name": "tl_sign",
            "type": "string",
            "value": "abc"
          },
          {"name":"startdate","type":"string","value":"2026-01-01"}
        ]""");
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job));
    when(reportEmailService.sendReportEmail(eq(7L), any(), any(), anyBoolean()))
        .thenReturn(new ReportEmailService.SendResult(1, false, false, null));

    scheduledReportJobService.executeScheduledReportJobById(1L);

    verify(reportEmailService).sendReportEmail(eq(7L), eq(List.of(
        new ReportParameter("tl_sign", "string", "abc"),
        new ReportParameter("startdate", "string", "2026-01-01"))), any(), anyBoolean());
  }

  @Test
  void unreadable_parameters_run_the_report_without_any() {
    var definition = new ReportDefinition();
    ReflectionTestUtils.setField(definition, "id", 7L);
    var job = job(1L, OWNER);
    job.setReportDefinition(definition);
    job.setRecipientEmails("person-a@example.org");
    job.setReportParameters("kein JSON");
    when(scheduledReportJobRepository.findById(1L)).thenReturn(Optional.of(job));
    when(reportEmailService.sendReportEmail(eq(7L), any(), any(), anyBoolean()))
        .thenReturn(new ReportEmailService.SendResult(1, false, false, null));

    scheduledReportJobService.executeScheduledReportJobById(1L);

    verify(reportEmailService).sendReportEmail(eq(7L), eq(List.of()), any(), anyBoolean());
  }

  private static ScheduledReportJob job(long id, Long ownerUserId) {
    var job = new ScheduledReportJob(id);
    job.setOwner(ownerUserId == null ? null : salatUserWithId(ownerUserId));
    return job;
  }
}

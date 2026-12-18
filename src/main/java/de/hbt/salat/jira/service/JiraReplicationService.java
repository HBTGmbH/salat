package de.hbt.salat.jira.service;

import static java.lang.Boolean.TRUE;
import static java.util.Objects.requireNonNull;
import static de.hbt.salat.jira.domain.JiraReplicationRun.Status.FAILED;
import static de.hbt.salat.jira.domain.JiraReplicationRun.Status.INCOMPLETE;
import static de.hbt.salat.jira.domain.JiraReplicationRun.Status.SKIPPED;
import static de.hbt.salat.jira.domain.JiraReplicationRun.Status.SUCCEEDED;
import static de.hbt.salat.jira.domain.JiraReplicationRunStep.Step.READ_TICKETS;
import static de.hbt.salat.jira.domain.JiraReplicationRunStep.Step.WRITE_WORKLOGS;
import static de.hbt.salat.jira.service.JiraCredentialRedaction.redacted;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.common.exception.ErrorCodeException;
import de.hbt.salat.common.util.DateTimeUtils;
import de.hbt.salat.jira.configuration.JiraSwitch;
import de.hbt.salat.jira.domain.ExcludedTicketKeys;
import de.hbt.salat.jira.domain.JiraAuthMethod;
import de.hbt.salat.jira.domain.JiraFieldConfig;
import de.hbt.salat.jira.domain.JiraReplicationConfig;
import de.hbt.salat.jira.domain.JiraReplicationRun;
import de.hbt.salat.jira.domain.JiraReplicationRun.Trigger;
import de.hbt.salat.jira.domain.JiraReplicationRunStep;
import de.hbt.salat.jira.domain.JiraTicket;
import de.hbt.salat.jira.persistence.JiraReplicationConfigRepository;
import de.hbt.salat.jira.persistence.JiraTicketImportRepository;
import de.hbt.salat.jira.persistence.JiraTicketRepository;

/**
 * Replicates the tickets of one scope from JIRA.
 *
 * <p>Management only, like everything around the replications. The hourly run passes as the job
 * user, which {@code AuthorizedUser#initForJob} makes a manager (→ ADR-0006).
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Authorized(requiresManager = true)
public class JiraReplicationService {

  private final JiraSearchClients searchClients;
  private final JiraReplicationConfigRepository configRepo;
  private final JiraTicketRepository ticketRepo;
  private final JiraWorklogSyncService worklogSyncService;
  private final JiraReplicationRunService runService;
  private final JiraScopes scopes;
  private final JiraTicketImportRepository importRepo;
  private final JiraCredentialStore credentialStore;
  private final MessageSource messageSource;
  private final JiraSwitch jiraSwitch;

  public List<JiraReplicationConfig> getEnabledReplications() {
    return configRepo.findByEnabledTrue();
  }

  /**
   * Runs a replication and records it in the run history (#1282): opens the run, which is also the
   * lock against a second run of the same replication, and writes its outcome at the end. The way
   * of the scheduled run and of the REST interface.
   *
   * @throws de.hbt.salat.common.exception.BusinessRuleException when the replication is still
   *     running — no row is written then, the caller decides what that means
   */
  public void runRecorded(long replicationId, Trigger trigger) {
    var run = runService.startRun(replicationId, trigger);
    continueRun(run.getId(), replicationId);
  }

  /**
   * Carries out a run that is already open (#1282) — the part of a manual run that goes on in the
   * background, after the row was written on the request thread. Ids rather than entities: the row
   * is read afresh at the end anyway, and between start and end lies the whole run.
   *
   * <p>A rate limit of JIRA (#1597) ends the run in its row without an exception: skipped, or failed
   * once the replication has done no work for longer than {@link #RATE_LIMIT_TOLERANCE}.
   */
  public void continueRun(long runId, long replicationId) {
    JiraCredentials credentials = null;
    JiraReplicationResult result;
    try {
      var cfg = configRepo.findById(replicationId)
          .orElseThrow(() -> new IllegalArgumentException("Unknown replication config id=" + replicationId));
      credentials = credentialStore.credentialsOf(cfg);
      result = runReplication(cfg, credentials, step -> recordStep(runId, step));
    } catch (JiraRateLimitedException ex) {
      finishRateLimited(runId, replicationId, ex);
      return;
    } catch (ErrorCodeException ex) {
      // A rule of the application, credentials that cannot be read above all (#1432): the history
      // says it in the words the form uses, not as a code.
      runService.finishRun(runId, FAILED, "Abgebrochen: " + germanTextOf(ex));
      throw ex;
    } catch (RuntimeException ex) {
      runService.finishRun(runId, FAILED, "Abgebrochen: " + redacted(ex, credentials));
      throw ex;
    }
    runService.finishRun(runId, result.status(), result.summary());
  }

  /**
   * How long a replication may do no work while JIRA rate-limits it before its run counts as failed
   * (#1597): six hourly runs. Until then a rate limit is a state of the other side, and the next run
   * picks up the changes from the watermark.
   */
  static final Duration RATE_LIMIT_TOLERANCE = Duration.ofHours(6);

  /**
   * Ends a run that JIRA rate-limited (#1597), also on the one retry: skipped with a WARN line, or
   * failed with an ERROR once the replication has done no work for longer than
   * {@link #RATE_LIMIT_TOLERANCE}. No stacktrace either way — the cause is known.
   */
  private void finishRateLimited(long runId, long replicationId, JiraRateLimitedException ex) {
    var idleSince = runService.idleSince(replicationId);
    var limitedTooLong = idleSince
        .map(since -> Duration.between(since, DateTimeUtils.now()).compareTo(RATE_LIMIT_TOLERANCE) > 0)
        .orElse(false);
    if (limitedTooLong) {
      var since = idleSince.get();
      log.error("JIRA replication {} rate-limited by JIRA (HTTP 429{}), no run did its work since {}",
          replicationId, retryAfterOf(ex), since);
      runService.finishRun(runId, FAILED, "Abgebrochen: JIRA begrenzt die Anfragen (HTTP 429), seit %s hat kein Lauf "
          .formatted(since.format(JiraReplicationRunService.STARTED_AT_FORMAT)) + "mehr Tickets gelesen.");
      return;
    }
    log.warn("JIRA replication {} skipped, rate-limited by JIRA (HTTP 429{})", replicationId, retryAfterOf(ex));
    runService.finishRun(runId, SKIPPED, rateLimitMessage(ex));
  }

  /** The message of a run or step that JIRA rate-limited (#1597), German like the run history. */
  private static String rateLimitMessage(JiraRateLimitedException ex) {
    return "Übersprungen: JIRA begrenzt gerade die Anfragen (HTTP 429%s). Der nächste Lauf holt die Änderungen nach."
        .formatted(retryAfterOf(ex));
  }

  private static String retryAfterOf(JiraRateLimitedException ex) {
    return ex.getRetryAfter() == null ? "" : ", Retry-After " + ex.getRetryAfter().toSeconds() + " s";
  }

  /**
   * Writes a step of the run (#1325). Recording is bookkeeping: should it fail, the run goes on and
   * ends as its work went — after the tickets the worklogs are still written, and a step that broke
   * off keeps its own exception. What is lost is the line on the page of the run, and the log says so.
   */
  private void recordStep(long runId, JiraReplicationRunStep step) {
    try {
      runService.recordStep(runId, step);
    } catch (RuntimeException ex) {
      log.warn("Step {} of JIRA replication run {} could not be recorded: {}", step.getStep(), runId,
          ex.getMessage(), ex);
    }
  }

  /** A run without a row in the run history, and without steps. */
  public JiraReplicationResult runReplication(long replicationId) {
    JiraReplicationConfig cfg = configRepo.findById(replicationId)
        .orElseThrow(() -> new IllegalArgumentException("Unknown replication config id=" + replicationId));
    return runReplication(cfg, credentialStore.credentialsOf(cfg), step -> { });
  }

  /** The first message of the exception in German, like every message of the run history. */
  private String germanTextOf(ErrorCodeException ex) {
    return ex.getMessages().stream().findFirst()
        .map(message -> messageSource.getMessage(message.getErrorCode().messageKey(),
            message.getArguments().toArray(), ex.getMessage(), Locale.GERMAN))
        .orElse(ex.getMessage());
  }

  /** The reason an exception gives, as the run history says it: in German, without the password. */
  private String reasonOf(RuntimeException ex, JiraCredentials credentials) {
    return ex instanceof ErrorCodeException errorCodeException
        ? germanTextOf(errorCodeException)
        : redacted(ex, credentials);
  }

  /**
   * The two steps of a run (#1325), each written once it has ended: reading the tickets, then writing
   * the worklogs. A step that breaks off is written as failed; a run that breaks off in the first step
   * does not reach the second, and leaves no entry for it.
   *
   * @param steps where the steps are written — nowhere for a run without a row in the run history
   */
  private JiraReplicationResult runReplication(JiraReplicationConfig cfg, JiraCredentials credentials,
                                               Consumer<JiraReplicationRunStep> steps) {
    // Opening the run asks already (#1458); this is for the ways that carry on a run or skip the row.
    jiraSwitch.requireEnabled();
    var tickets = readTickets(cfg, credentials, steps);
    var worklogs = writeWorklogs(cfg, credentials, steps);
    return new JiraReplicationResult(tickets.fetched(), tickets.written(), tickets.failed(), tickets.skipped(),
        tickets.skippedTickets(), tickets.excluded(), worklogs.error(), worklogs.failed());
  }

  /**
   * The step „Tickets lesen". Issues that could not be processed make it incomplete, as they make
   * the run incomplete (#1325): the rest went through, and the watermark stops at them, so the next
   * run asks for them again (#841). Only a step that breaks off fails.
   */
  private TicketReading readTickets(JiraReplicationConfig cfg, JiraCredentials credentials,
                                    Consumer<JiraReplicationRunStep> steps) {
    var startedAt = DateTimeUtils.now();
    TicketReading reading;
    try {
      reading = replicateTickets(cfg, credentials);
    } catch (JiraRateLimitedException ex) {
      recordStep(steps, READ_TICKETS, startedAt, SKIPPED, rateLimitMessage(ex));
      throw ex;
    } catch (RuntimeException ex) {
      recordFailedStep(steps, READ_TICKETS, startedAt, reasonOf(ex, credentials));
      throw ex;
    }
    steps.accept(JiraReplicationRunStep.builder()
        .step(READ_TICKETS)
        .startedAt(startedAt)
        .finishedAt(DateTimeUtils.now())
        .status(reading.failed() > 0 ? INCOMPLETE : SUCCEEDED)
        .ticketsFetched(reading.fetched())
        .ticketsWritten(reading.written())
        .ticketsFailed(reading.failed())
        .ticketsSkipped(reading.skipped())
        .ticketsRemoved(reading.removed())
        .ticketsExcluded(reading.excluded())
        .parentChainsResolved(reading.parentChainsResolved())
        .message(JiraReplicationResult.ticketRemarks(reading.failed(), reading.skipped(), reading.skippedTickets(),
            reading.excluded()))
        .build());
    return reading;
  }

  /**
   * The step „Worklogs schreiben" (#1007), last, and with its own safety net: the worklogs are
   * written against the tickets this run has just replicated, and a failure while writing them must
   * not take the watermark with it. Re-fetching the same tickets next time is harmless; losing the
   * watermark is not.
   *
   * <p>Switched off, the sync leaves no step. Single worklogs that could not be written make the step
   * incomplete, not failed (#1325): the rest went through, and the next run tries those again.
   */
  private WorklogWriting writeWorklogs(JiraReplicationConfig cfg, JiraCredentials credentials,
                                       Consumer<JiraReplicationRunStep> steps) {
    var startedAt = DateTimeUtils.now();
    var syncCredentials = credentials;
    Optional<JiraWorklogSyncResult> outcome;
    try {
      // An OAuth access token lives an hour (#1417): the worklogs get a fresh one rather than the one
      // the search started with, which a long search may have used up.
      if (credentials.method() == JiraAuthMethod.OAUTH && TRUE.equals(cfg.getWorklogSyncEnabled())) {
        syncCredentials = credentialStore.credentialsOf(cfg);
      }
      outcome = worklogSyncService.sync(cfg, syncCredentials);
    } catch (JiraRateLimitedException ex) {
      // The tickets are read, the worklogs written so far are remembered; the next run writes the rest (#1597).
      log.warn("Worklog sync of {} skipped, rate-limited by JIRA (HTTP 429{})", cfg.getName(), retryAfterOf(ex));
      recordStep(steps, WRITE_WORKLOGS, startedAt, SKIPPED, rateLimitMessage(ex));
      return WorklogWriting.NOTHING;
    } catch (ErrorCodeException ex) {
      log.error("Worklog sync failed after the replication of {}: {}", cfg.getName(), ex.getMessage());
      return failedWorklogStep(steps, startedAt, germanTextOf(ex));
    } catch (RuntimeException ex) {
      log.error("Worklog sync failed after the replication of {}: {}", cfg.getName(), ex.getMessage(), ex);
      return failedWorklogStep(steps, startedAt, redacted(ex, syncCredentials));
    }
    if (outcome.isEmpty()) {
      return WorklogWriting.NOTHING;
    }
    var sync = outcome.get();
    var step = JiraReplicationRunStep.builder()
        .step(WRITE_WORKLOGS)
        .startedAt(startedAt)
        .finishedAt(DateTimeUtils.now())
        .message(sync.message());
    if (sync.isSkipped()) {
      steps.accept(step.status(SKIPPED).build());
      return WorklogWriting.NOTHING;
    }
    steps.accept(step
        .status(sync.failed() > 0 ? INCOMPLETE : SUCCEEDED)
        .worklogsFrom(sync.from())
        .worklogsUntil(sync.until())
        .worklogsCreated(sync.created())
        .worklogsUpdated(sync.updated())
        .worklogsDeleted(sync.deleted())
        .worklogsUnchanged(sync.unchanged())
        .worklogsKept(sync.kept())
        .worklogsFailed(sync.failed())
        .build());
    return new WorklogWriting(null, sync.failed());
  }

  private static WorklogWriting failedWorklogStep(Consumer<JiraReplicationRunStep> steps, LocalDateTime startedAt,
                                                  String reason) {
    recordFailedStep(steps, WRITE_WORKLOGS, startedAt, reason);
    return new WorklogWriting(reason, 0);
  }

  /** A step that broke off. */
  private static void recordFailedStep(Consumer<JiraReplicationRunStep> steps, JiraReplicationRunStep.Step step,
                                       LocalDateTime startedAt, String reason) {
    recordStep(steps, step, startedAt, FAILED, reason);
  }

  /** A step that ended without counters: broke off, or skipped (#1597). */
  private static void recordStep(Consumer<JiraReplicationRunStep> steps, JiraReplicationRunStep.Step step,
                                 LocalDateTime startedAt, JiraReplicationRun.Status status, String message) {
    steps.accept(JiraReplicationRunStep.builder()
        .step(step)
        .startedAt(startedAt)
        .finishedAt(DateTimeUtils.now())
        .status(status)
        .message(message)
        .build());
  }

  /** What reading the tickets did. */
  private record TicketReading(int fetched, int written, int failed, int skipped, List<String> skippedTickets,
                               int removed, int excluded, int parentChainsResolved) {

  }

  /**
   * What writing the worklogs did, as far as the run is concerned.
   *
   * @param error why the sync broke off, {@code null} when it did not
   * @param failed the single worklogs it could not write
   */
  private record WorklogWriting(String error, int failed) {

    /** Switched off, or nothing to work on. */
    static final WorklogWriting NOTHING = new WorklogWriting(null, 0);

  }

  private TicketReading replicateTickets(JiraReplicationConfig cfg, JiraCredentials credentials) {
    requireNonNull(cfg.getBaseUrl(), "baseUrl");
    requireNonNull(cfg.getJql(), "jql");

    int pageSize = cfg.getPageSize() != null && cfg.getPageSize() > 0 ? cfg.getPageSize() : 100;
    var fieldConfig = JiraFieldConfig.from(cfg);
    // The scope as the order tree names it now (#1323), for the log.
    var scopeSign = scopes.signOf(cfg.getCustomerorderId(), cfg.getSuborderId());

    log.info("Starting JIRA replication: id={}, name={}, scopeSign={}, apiFlavor={}, "
            + "pageSize={}, additionalFields={}, inheritedFields={}",
        cfg.getId(), cfg.getName(), scopeSign, cfg.getApiFlavor(), pageSize,
        fieldConfig.fieldPaths(), fieldConfig.inheritedFieldPaths());

    // Note: We do not modify JQL per requirement. We filter during upsert by updated timestamp.
    // The baseline comes solely from the config watermark, which is only written after a run has
    // completed (see below). Deriving it from the stored tickets would let a single ticket saved by
    // an aborted run raise the bar for all other tickets of that customer order, permanently
    // skipping the ones that were never fetched. Re-fetching is harmless — upsertIfChanged is
    // idempotent — so the failure mode has to be "fetch again", never "skip".
    var baseline = cfg.getLastMaxUpdated();
    int processed = 0;
    LocalDateTime newMax = baseline;

    // What the run could not store (#841). The oldest of those timestamps caps the watermark below,
    // and an issue that did not even carry a readable one holds it where it was.
    int failed = 0;
    // Tickets another replication maintains (#1386): left alone, but counted, because two replications
    // delivering the same tickets into one scope is a JQL to correct.
    int skipped = 0;
    var skippedTickets = new ArrayList<String>();
    // The tickets the configuration excludes (#1630): not taken over, whatever the watermark, and no
    // parent for anybody. Counted, so that the run says what it left out.
    var excluded = ExcludedTicketKeys.of(cfg.getExcludedTicketKeys());
    int excludedCount = 0;
    // The parents the tickets of this run name by id (#1392), by ticket key: translated once the run
    // has stored every ticket an id may name.
    var parentIdsToTranslate = new HashMap<String, List<JiraParentReference>>();
    LocalDateTime oldestFailure = null;
    boolean failureWithoutTimestamp = false;

    var fields = buildFieldList(cfg, fieldConfig);
    var jql = appendMaxUpdated(cfg.getJql(), baseline);
    var request = new JiraSearchRequest(
        credentials.baseUrl(cfg.getBaseUrl()), credentials, jql, fields, pageSize);

    // Which of the configured fields any answer actually carried. JIRA either rejects an unknown
    // field id with HTTP 400 — the run then fails visibly — or drops it silently, and that second
    // case is what this catches: a typo would otherwise show up as a field that simply stays empty.
    var answeredFields = new HashSet<String>();
    int fetched = 0;

    // Only a run without a watermark sees every ticket the JQL matches, so only such a run can tell
    // which of the stored ones it no longer matches (#1167). A run from the watermark sees nothing
    // but the changed ones and collects nothing.
    Set<Long> seenJiraIds = baseline == null ? new HashSet<>() : null;

    // The client pages lazily, so a failure on a later page surfaces from here and aborts the run
    // before the watermark below is written.
    var issues = searchClients.forFlavor(cfg.getApiFlavor()).search(request);
    while (issues.hasNext()) {
      var issue = issues.next();
      try {
        fetched++;
        if (issue.getFields() != null) answeredFields.addAll(issue.getFields().keySet());
        long jiraId = Long.parseLong(issue.getId());
        if (seenJiraIds != null) seenJiraIds.add(jiraId);
        if (excluded.contains(issue.getKey())) {
          // Left out on purpose; its own removal below takes care of a copy from before the exclusion.
          // Its timestamp still moves the watermark: it was handled, there is nothing to fetch again.
          excludedCount++;
        } else {
          var upsert = upsertIfChanged(cfg, fieldConfig, jiraId, issue, skippedTickets, parentIdsToTranslate, excluded);
          if (upsert == Upsert.WRITTEN) {
            processed++;
          } else if (upsert == Upsert.SKIPPED) {
            skipped++;
          }
        }
        var updated = toDateTime(getString(issue.getFields(), "updated"));
        if (updated != null && (newMax == null || updated.isAfter(newMax))) newMax = updated;
      } catch (Exception ex) {
        failed++;
        log.error(
            "Failed to process issue {} in replication {}: {}",
            issue.getKey(), cfg.getName(), ex.getMessage(), ex
        );
        var failedUpdated = readUpdated(issue);
        if (failedUpdated == null) failureWithoutTimestamp = true;
        else if (oldestFailure == null || failedUpdated.isBefore(oldestFailure)) {
          oldestFailure = failedUpdated;
        }
      }
    }
    warnAboutUnansweredFields(cfg, fieldConfig, answeredFields, fetched);

    // Loaded once for both steps. The removal comes first, so that a removed parent no longer
    // passes values on in this very run.
    var tickets = new ArrayList<>(ticketRepo.findInScope(cfg.getCustomerorderId(), cfg.getSuborderId()));
    int removed = seenJiraIds != null ? removeUnseenTickets(cfg, scopeSign, tickets, seenJiraIds, failed) : 0;
    removeExcludedTickets(cfg, scopeSign, tickets, excluded);

    var reparented = new ArrayList<>(translateParentIds(cfg, tickets, parentIdsToTranslate));
    reparented.addAll(releaseFromExcludedParents(tickets, excluded));
    int parentChainsResolved = resolveParentChains(cfg, scopeSign, tickets, reparented);

    // Update last_max_updated if progressed - but never past an issue this run failed to store
    newMax = capBelowFailures(newMax, baseline, oldestFailure, failureWithoutTimestamp);
    boolean advanced = newMax != null && (baseline == null || newMax.isAfter(baseline));
    if (advanced) {
      cfg.setLastMaxUpdated(newMax);
      configRepo.save(cfg);
    }
    warnAboutFailedIssues(cfg, failed, advanced, newMax);

    log.info("Finished JIRA replication: name={}, processed={} (updated/inserted)", cfg.getName(), processed);
    return new TicketReading(fetched, processed, failed, skipped, skippedTickets, removed, excludedCount,
        parentChainsResolved);
  }

  /**
   * Removes the tickets of this scope that a complete run did not see (#1167): moved to a project the
   * JQL does not match, or left out by a JQL that was narrowed. Neither case is reported by JIRA —
   * the ticket is simply missing from the answer.
   *
   * <p>Only after a clean run. An aborted one never gets here, its exception is already on the way
   * out. One issue that could not be processed is enough to skip it: the ids seen are then not
   * reliable, not least because parsing the id may itself have been the failure.
   *
   * <p>The stale tickets are picked from the scope's tickets in memory and deleted one by one by
   * their primary key, rather than with a {@code not in} over every id the run saw: that list grows
   * with the scope, the stale ones are usually a handful. They are also dropped from
   * {@code tickets}, which the parent chains are resolved on next.
   *
   * <p>The count goes to the log with the replication and its scope. A JQL narrowed by mistake shows
   * up here first. Bookings are not affected: their ticket reference is free text, not a foreign key
   * (#982). Nor are the worklogs written on these tickets — see {@link JiraWorklogSyncService}.
   */
  private int removeUnseenTickets(JiraReplicationConfig cfg, String scopeSign, List<JiraTicket> tickets,
                                  Set<Long> seenJiraIds, int failed) {
    if (failed > 0) {
      log.warn("Replication {} fetched everything the JQL matches, but {} issues could not be "
          + "processed - tickets of scope {} no longer matched are not removed in this run",
          cfg.getName(), failed, scopeSign);
      return 0;
    }
    // Only its own tickets (#1386): who maintains a ticket is its foreign key. One maintained by hand,
    // by another replication, or left behind by a deleted one is not this run's to remove.
    var unseen = tickets.stream()
        .filter(ticket -> isMaintainedBy(ticket, cfg) && !seenJiraIds.contains(ticket.getJiraId()))
        .toList();
    if (!unseen.isEmpty()) {
      ticketRepo.deleteAll(unseen);
      tickets.removeAll(unseen);
    }
    log.info("Removed {} tickets of scope {} no longer matched by the JQL of replication {}",
        unseen.size(), scopeSign, cfg.getName());
    return unseen.size();
  }

  /**
   * Removes the tickets of this replication the configuration excludes (#1630), in every run - a key
   * excluded after it was replicated is gone with the next run, whatever the watermark. Only its own
   * tickets, as with the ones no longer matched: one maintained by hand or by another replication is
   * not this run's to remove. Dropped from {@code tickets} as well, before the parent chains are
   * resolved, so that an excluded parent passes nothing on in this very run.
   */
  private void removeExcludedTickets(JiraReplicationConfig cfg, String scopeSign, List<JiraTicket> tickets,
                                     ExcludedTicketKeys excluded) {
    if (excluded.isEmpty()) return;
    var gone = tickets.stream()
        .filter(ticket -> isMaintainedBy(ticket, cfg) && excluded.contains(ticket.getKey()))
        .toList();
    if (gone.isEmpty()) return;
    ticketRepo.deleteAll(gone);
    tickets.removeAll(gone);
    log.info("Removed {} tickets of scope {} excluded by the configuration of replication {}: {}",
        gone.size(), scopeSign, cfg.getName(), gone.stream().map(JiraTicket::getKey).toList());
  }

  /**
   * The children of an excluded ticket become roots (#1630): a parent reference to an excluded key is
   * none, for every ticket of the scope - the hierarchy is derived, and it is derived without the
   * excluded ticket. {@link #extractParentReferences} does the same for what the run reads from JIRA;
   * this covers what was stored before the exclusion, or by somebody else.
   *
   * @return the tickets whose parent was cleared, to be saved
   */
  private static List<JiraTicket> releaseFromExcludedParents(List<JiraTicket> tickets, ExcludedTicketKeys excluded) {
    if (excluded.isEmpty()) return List.of();
    var released = new ArrayList<JiraTicket>();
    for (var ticket : tickets) {
      if (excluded.contains(ticket.getParentKey())) {
        ticket.setParentKey(null);
        released.add(ticket);
      }
    }
    return released;
  }

  /**
   * Walks the parent chains within the scope of this replication, once per ticket: it writes the
   * top-level key and resolves the inherited fields (#881) in the same pass. Scoped, not global: an
   * issue key is only unique per scope — two JIRA instances can hand out the same key — and a parent
   * chain never crosses that boundary anyway. Since #1025 a scope can be one suborder rather than a
   * whole order, and the chain stops at that boundary just as it used to stop at the order's.
   *
   * <p>Every ticket is resolved again on every run, not just the ones the run touched. That is what
   * makes the inheritance heal itself when a value is set at a higher level later on: the ancestor
   * changes, the children do not, and JIRA reports only the ancestor as updated.
   *
   * @return how many tickets were written again for it
   */
  private int resolveParentChains(JiraReplicationConfig cfg, String scopeSign, List<JiraTicket> tickets,
                                   List<JiraTicket> reparented) {
    // Every ticket of the scope, whoever maintains it (#1386): these values are derived, never entered,
    // and the page writing a ticket by hand derives them the same way.
    var configs = new ArrayList<>(configRepo.findInScope(cfg.getCustomerorderId(), cfg.getSuborderId()));
    configs.removeIf(other -> Objects.equals(other.getId(), cfg.getId()));
    configs.add(cfg);
    var latestImport = importRepo.findLatestInScope(cfg.getCustomerorderId(), cfg.getSuborderId(), PageRequest.of(0, 1))
        .stream().findFirst();
    var inherited = JiraTicketChains.inheritedFields(configs, latestImport);
    var changed = new LinkedHashSet<>(reparented);
    changed.addAll(JiraTicketChains.resolve(tickets, inherited));
    log.info("Resolved parent chains for {} changed tickets of scope {} with inherited fields {}",
        changed.size(), scopeSign, inherited);
    ticketRepo.saveAll(new ArrayList<>(changed));
    return changed.size();
  }

  /**
   * Translates the parents the tickets of this run name by id into keys (#1392). Only now: the parent
   * may come later in the same run than the child naming it. An id that names no ticket is skipped,
   * and the next reference counts.
   *
   * @return the tickets whose parent changed, to be saved
   */
  private static List<JiraTicket> translateParentIds(JiraReplicationConfig cfg, List<JiraTicket> tickets,
                                                     Map<String, List<JiraParentReference>> parentIdsToTranslate) {
    if (parentIdsToTranslate.isEmpty()) return List.of();
    var keysByJiraId = keysByJiraId(cfg, tickets);
    var reparented = new ArrayList<JiraTicket>();
    for (var ticket : tickets) {
      var references = parentIdsToTranslate.get(ticket.getKey());
      if (references == null) continue;
      var parentKey = JiraParentReference.firstParentKey(references, ticket.getKey(), keysByJiraId);
      if (Objects.equals(parentKey, ticket.getParentKey())) continue;
      ticket.setParentKey(parentKey);
      reparented.add(ticket);
    }
    return reparented;
  }

  /**
   * The keys an id of this replication translates into. Not every JIRA id of the scope: an id is unique
   * per replication only, and another replication of the scope may read another JIRA instance with
   * the same numeric ids. So its own tickets count, and after them those nobody maintains — the same
   * order in which {@link #upsertIfChanged} finds the ticket of an issue by its id, which takes a
   * ticket nobody maintains over as the same issue. The tickets of other replications do not count.
   */
  private static Map<Long, String> keysByJiraId(JiraReplicationConfig cfg, List<JiraTicket> tickets) {
    var keys = new HashMap<Long, String>();
    for (var ticket : tickets) {
      if (ticket.getJiraId() != null && !ticket.isReplicated()) keys.putIfAbsent(ticket.getJiraId(), ticket.getKey());
    }
    for (var ticket : tickets) {
      if (ticket.getJiraId() != null && isMaintainedBy(ticket, cfg)) keys.put(ticket.getJiraId(), ticket.getKey());
    }
    return keys;
  }


  /**
   * The watermark must not move past an issue the run could not store (#841). The next run asks JIRA
   * for {@code updated >= watermark}, so an issue below that bar is never offered again: the run
   * counts as successful and the ticket is missing from the database for good. A failure therefore
   * pulls the new maximum back under the oldest failed issue — the next run fetches that window once
   * more, which costs nothing because {@link #upsertIfChanged} is idempotent.
   *
   * <p>An issue whose own {@code updated} could not be read gives no position to cap at, so the
   * watermark stays where it was. Both cases mean the same for a <em>permanently</em> failing issue:
   * the watermark stops advancing and every run fetches the same window again. That is the right
   * direction — fetch again rather than skip — and it makes the failure something that has to be
   * dealt with instead of one that disappears quietly. {@link #warnAboutFailedIssues} says so in the
   * log.
   */
  private static LocalDateTime capBelowFailures(LocalDateTime newMax, LocalDateTime baseline,
                                                LocalDateTime oldestFailure, boolean failureWithoutTimestamp) {
    if (failureWithoutTimestamp) return baseline;
    if (oldestFailure == null || newMax == null || newMax.isBefore(oldestFailure)) return newMax;
    // A second is enough of a step back: the JQL filter is written with day granularity anyway, so
    // the next run asks from the failed issue's own day on.
    return oldestFailure.minusSeconds(1);
  }

  /**
   * The failures of a run as one line, next to the single {@code ERROR} per issue: the count alone
   * says whether a run needs attention, and what it did to the watermark says how urgently.
   */
  private void warnAboutFailedIssues(JiraReplicationConfig cfg, int failed, boolean advanced,
                                     LocalDateTime watermark) {
    if (failed == 0) return;
    if (advanced) {
      log.warn("{} issues of replication {} could not be processed - the watermark was held back to "
              + "{} so that the next run asks for them again",
          failed, cfg.getName(), watermark);
    } else {
      log.warn("{} issues of replication {} could not be processed - the watermark does not advance "
              + "and every run fetches the same window again until the cause is fixed",
          failed, cfg.getName());
    }
  }

  /** The issue's {@code updated}, or {@code null} when it is missing or not readable as a date. */
  private LocalDateTime readUpdated(JiraIssue issue) {
    try {
      return toDateTime(getString(issue.getFields(), "updated"));
    } catch (Exception ex) {
      return null;
    }
  }

  /**
   * A configured field that no answer of this run carried at all. JIRA Server drops an unknown field
   * id without a word, so the only sign of a typo is that the field never arrives.
   */
  private void warnAboutUnansweredFields(JiraReplicationConfig cfg, JiraFieldConfig fieldConfig,
                                         Set<String> answeredFields, int fetchedIssues) {
    // Without an answer to look at, every field is trivially missing.
    if (fieldConfig.isEmpty() || fetchedIssues == 0) return;
    var unanswered = fieldConfig.requestKeys().stream()
        .filter(field -> !answeredFields.contains(field))
        .toList();
    if (unanswered.isEmpty()) return;
    log.warn("Configured JIRA fields {} were not part of any of the {} issues answered in "
            + "replication {} - check the field ids of that config",
        unanswered, fetchedIssues, cfg.getName());
  }

  private String appendMaxUpdated(String jql, LocalDateTime lastMaxUpdated) {
    if (lastMaxUpdated == null) return jql;
    if (jql == null || jql.isBlank()) return "updated >= '" + lastMaxUpdated.toLocalDate() + "'";
    return "(" + jql + ") AND updated >= '" + lastMaxUpdated.toLocalDate() + "'";
  }

  private List<String> buildFieldList(JiraReplicationConfig cfg, JiraFieldConfig fieldConfig) {
    List<String> fields = new ArrayList<>();
    fields.add("summary");
    fields.add("issuetype");
    fields.add("labels");
    fields.add("created");
    fields.add("updated");
    fields.add("parent");
    if (cfg.getParentFieldNames() != null && !cfg.getParentFieldNames().isBlank()) {
      for (String f : cfg.getParentFieldNames().split(",")) {
        String trimmed = f.trim();
        if (!trimmed.isEmpty()) fields.add(trimmed);
      }
    }
    // JIRA only accepts top-level ids here; a path is requested by its head.
    for (String f : fieldConfig.requestKeys()) {
      if (!fields.contains(f)) fields.add(f);
    }
    return fields;
  }

  /** What became of one issue. */
  private enum Upsert { WRITTEN, UNCHANGED, SKIPPED }

  /**
   * @param skippedTickets collects the first skipped tickets with the replication that maintains them,
   *     for the message of the run
   * @param parentIdsToTranslate collects the parent references of a written ticket that names a parent
   *     by id, by the ticket's key
   */
  private Upsert upsertIfChanged(JiraReplicationConfig cfg, JiraFieldConfig fieldConfig, long jiraId,
                                 JiraIssue issue, List<String> skippedTickets,
                                 Map<String, List<JiraParentReference>> parentIdsToTranslate,
                                 ExcludedTicketKeys excluded) {
    // Its own ticket by the JIRA id, otherwise the ticket of the scope with the key, otherwise one
    // nobody maintains with the JIRA id (#1386). A JIRA id is unique per replication, not per scope:
    // another replication of the scope may read another JIRA instance with the same numeric ids. A
    // ticket nobody maintains — entered by hand, or left behind by a deleted replication — is taken
    // over: this replication fills in its JIRA id and keeps it from here on. One another replication
    // maintains is skipped and stays with it.
    var existing = ticketRepo.findMaintainedByJiraId(cfg.getId(), jiraId)
        .or(() -> ticketRepo.findInScopeByKey(cfg.getCustomerorderId(), cfg.getSuborderId(), issue.getKey()))
        .or(() -> ticketRepo.findUnmaintainedInScopeByJiraId(cfg.getCustomerorderId(), cfg.getSuborderId(), jiraId)
            .stream().findFirst())
        .orElse(null);
    if (maintainedByAnotherReplication(existing, cfg)) {
      return skip(cfg, issue.getKey(), existing, skippedTickets);
    }
    // Renamed in JIRA — moved to another project — to a key another ticket of the scope carries.
    var keyHolder = keyTakenByAnotherTicket(cfg, existing, issue.getKey());
    if (keyHolder != null) {
      if (maintainedByAnotherReplication(keyHolder, cfg)) {
        return skip(cfg, issue.getKey(), keyHolder, skippedTickets);
      }
      // By hand, left behind, or a stale one of its own: the same issue under the key JIRA gives it
      // now. It gives way before the rename, which would otherwise hit the unique key on every run.
      log.info("Replication {} replaces ticket {} (id {}) by its issue {}, renamed to that key in JIRA",
          cfg.getName(), keyHolder.getKey(), keyHolder.getId(), existing.getKey());
      ticketRepo.delete(keyHolder);
      ticketRepo.flush();
    }
    var fields = issue.getFields();
    var updatedTs = toDateTime(getString(fields, "updated"));

    // Global baseline filter per requirement. A ticket this replication does not maintain yet — one
    // taken over, or left behind by a deleted replication — is written even when JIRA reports it as
    // unchanged, or it would never point at the replication that keeps it now.
    // Only while the ticket was written with the field list that is configured now. After a change
    // to that list JIRA still reports the ticket as unchanged - its `updated` has not moved - so
    // this is the point where the new fields would never reach an already replicated ticket.
    boolean ownWithCurrentFields = existing != null && isMaintainedBy(existing, cfg)
        && Objects.equals(existing.getFieldConfigHash(), fieldConfig.hash());
    if (ownWithCurrentFields && notUpdatedSince(existing, updatedTs) && parentIsKeyOrNone(existing)) {
      return Upsert.UNCHANGED;
    }

    var t = existing != null ? existing : new JiraTicket();
    t.setCustomerorder(cfg.getCustomerorder());
    t.setSuborder(cfg.getSuborder());
    t.setReplication(cfg);
    t.setJiraId(jiraId);
    t.setKey(issue.getKey());
    t.setSummary(safe(getString(fields, "summary"), 1024));
    t.setIssueType(getIssueTypeName(fields));
    t.setLabels(getString(fields, "labels", ","));
    t.setCreatedTs(toDateTime(getString(fields, "created")));
    t.setUpdatedTs(updatedTs);

    // A key is final. An id waits for the end of the run, and until then the column holds the id: a
    // run aborted in between leaves a parent that is no key, and the next run writes the ticket again.
    var parentReferences = extractParentReferences(cfg, fields, excluded);
    t.setParentKey(untranslatedParent(parentReferences, issue.getKey()));
    if (parentReferences.stream().anyMatch(reference -> !reference.isByKey())) {
      parentIdsToTranslate.put(issue.getKey(), parentReferences);
    }

    t.setCustomFields(extractCustomFields(fieldConfig, fields));
    t.setFieldConfigHash(fieldConfig.hash());

    ticketRepo.save(t);
    return Upsert.WRITTEN;
  }

  /**
   * Whether the stored parent is a key, or there is none. Not so for one stored before #1392 — an id,
   * the text form of an object — nor for an id an aborted run left untranslated: such a ticket is
   * written again even though JIRA reports it unchanged, so a run without watermark corrects them all.
   */
  private static boolean parentIsKeyOrNone(JiraTicket ticket) {
    return ticket.getParentKey() == null
        || JiraParentReference.of(ticket.getParentKey()).filter(JiraParentReference::isByKey).isPresent();
  }

  /** Whether JIRA reports nothing newer than what the ticket was last written with. */
  private static boolean notUpdatedSince(JiraTicket ticket, LocalDateTime updatedTs) {
    return ticket.getUpdatedTs() != null && (updatedTs == null || !updatedTs.isAfter(ticket.getUpdatedTs()));
  }

  private static boolean maintainedByAnotherReplication(JiraTicket ticket, JiraReplicationConfig cfg) {
    return ticket != null && ticket.isReplicated() && !isMaintainedBy(ticket, cfg);
  }

  /** The other ticket of the scope carrying {@code key}, where {@code existing} is about to take it. */
  private JiraTicket keyTakenByAnotherTicket(JiraReplicationConfig cfg, JiraTicket existing, String key) {
    if (existing == null || Objects.equals(existing.getKey(), key)) return null;
    return ticketRepo.findInScopeByKey(cfg.getCustomerorderId(), cfg.getSuborderId(), key)
        .filter(holder -> !Objects.equals(holder.getId(), existing.getId()))
        .orElse(null);
  }

  private Upsert skip(JiraReplicationConfig cfg, String key, JiraTicket maintained, List<String> skippedTickets) {
    log.warn("Replication {} skips ticket {}: replication {} maintains it in the same scope - "
            + "the two deliver the same key",
        cfg.getName(), key, maintained.getReplication().getName());
    if (skippedTickets.size() < JiraReplicationResult.SKIPPED_NAMED) {
      skippedTickets.add(key + " (" + maintained.getReplication().getName() + ")");
    }
    return Upsert.SKIPPED;
  }

  private static boolean isMaintainedBy(JiraTicket ticket, JiraReplicationConfig cfg) {
    return ticket.getReplication() != null && Objects.equals(ticket.getReplication().getId(), cfg.getId());
  }

  /**
   * The configured fields as this ticket carries them (#881). {@code null} rather than an empty map
   * when nothing is configured or nothing is set — see {@link JiraTicket#getCustomFields()}.
   */
  private static Map<String, String> extractCustomFields(JiraFieldConfig fieldConfig, Map<String, Object> fields) {
    if (fieldConfig.isEmpty() || fields == null) return null;
    var values = new TreeMap<String, String>();
    for (var path : fieldConfig.fieldPaths()) {
      var value = JiraFieldValues.toValue(fields, path);
      if (value != null) values.put(path, value);
    }
    return values.isEmpty() ? null : values;
  }

  /**
   * How the issue names its parent, in the order that counts (#1392): the standard {@code parent}
   * first, then the configured parent fields in their order. Each is read as
   * {@link JiraParentReference#of} reads it — a key, an id, or an object with either.
   */
  private static List<JiraParentReference> extractParentReferences(JiraReplicationConfig cfg, Map<String, Object> fields,
                                                                   ExcludedTicketKeys excluded) {
    var references = new ArrayList<JiraParentReference>();
    JiraParentReference.of(fields.get("parent")).ifPresent(references::add);
    if (cfg.getParentFieldNames() != null && !cfg.getParentFieldNames().isBlank()) {
      for (String f : cfg.getParentFieldNames().split(",")) {
        String trimmed = f.trim();
        if (trimmed.isEmpty()) continue;
        JiraParentReference.of(fields.get(trimmed)).ifPresent(references::add);
      }
    }
    // A reference to an excluded ticket is none (#1630): the children of an excluded ticket are roots.
    // One by id is left to the end of the run, where it names no ticket and the next reference counts.
    references.removeIf(reference -> reference.isByKey() && excluded.contains(reference.asStored()));
    return references;
  }

  /** The first parent the issue names, an id as it is until the end of the run translates it. */
  private static String untranslatedParent(List<JiraParentReference> references, String ownKey) {
    return references.stream()
        .map(JiraParentReference::asStored)
        .filter(parent -> !parent.equals(ownKey))
        .findFirst()
        .orElse(null);
  }

  private static String safe(String s, int max) {
    if (s == null) return null;

    // Nicht-ISO-8859-1-Zeichen entfernen (Latin-1: U+0000 .. U+00FF)
    var sb = new StringBuilder(s.length());
    s.trim().codePoints()
        .filter(cp -> cp <= 0x00FF)
        .forEach(sb::appendCodePoint);
    s = sb.toString();

    if (s.length() <= max) return s;
    return s.substring(0, max);
  }

  private LocalDateTime toDateTime(String dateTimeValue) {
    if (dateTimeValue == null || dateTimeValue.isBlank()) {
      return null;
    }
    // e.g. 2024-05-31T13:43:33.000+0200; strip fraction/offset, but tolerate a
    // value without a seconds field (LocalDateTime.parse accepts yyyy-MM-ddTHH:mm).
    String s = dateTimeValue.length() >= 19 ? dateTimeValue.substring(0, 19) : dateTimeValue;
    return LocalDateTime.parse(s);
  }

  private static String getString(Map<?, ?> map, String key) {
    if (map == null) return null;
    Object v = map.get(key);
    if (v == null) return null;
    if (v instanceof String s) return s;
    return String.valueOf(v);
  }

  private static String getString(Map<?, ?> map, String key, String delimiter) {
    if (map == null) return null;
    Object v = map.get(key);
    if (v == null) return null;
    if (v instanceof String s) return s;
    if (v instanceof List<?> l) return l.stream().map(Object::toString).map(String::trim).collect(Collectors.joining(delimiter));
    return String.valueOf(v);
  }

  private static String getIssueTypeName(Map<String, Object> fields) {
    Object it = fields.get("issuetype");
    if (it instanceof Map<?,?> m) {
      Object name = m.get("name");
      if (name instanceof String s) return s;
    }
    return null;
  }
}

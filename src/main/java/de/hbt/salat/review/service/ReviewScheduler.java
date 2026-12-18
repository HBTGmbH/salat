package de.hbt.salat.review.service;

import static org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes;
import static org.springframework.web.context.request.RequestContextHolder.setRequestAttributes;

import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.common.scheduling.SchedulerRequestAttributes;
import de.hbt.salat.common.util.ClockProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Announces the year review once a day to whoever has not been told yet (#1626) - the pattern of
 * {@code AchievementScheduler}. Before the review's day the run finds nothing to do; from then on it
 * catches everybody once, and later whoever joins.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewScheduler {

  private final ReviewNotificationService reviewNotificationService;
  private final ObjectProvider<AuthorizedUser> authorizedUserProvider;

  @Scheduled(cron = "${salat.review.notify-cron:0 30 7 * * *}")
  public void run() {
    setRequestAttributes(new SchedulerRequestAttributes(), true);
    try {
      authorizedUserProvider.getObject().initForJob();
      reviewNotificationService.notifyAvailable(ClockProvider.today());
    } catch (Exception e) {
      log.error("Review scheduler failed", e);
    } finally {
      // the scope goes with the bean inside it, see SchedulerRequestAttributes (#1084)
      resetRequestAttributes();
    }
  }
}

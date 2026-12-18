package de.hbt.salat.review.service;

import de.hbt.salat.common.notification.NotificationKind;
import de.hbt.salat.common.notification.NotificationKindContributor;
import java.util.List;
import org.springframework.stereotype.Component;

/** The announcement that the year review is there (#1626), once a year. The bell is on, mail starts off. */
@Component
public class ReviewNotificationKinds implements NotificationKindContributor {

  public static final NotificationKind REVIEW_AVAILABLE = NotificationKind.of("review-available", 50, false);

  @Override
  public List<NotificationKind> getNotificationKinds() {
    return List.of(REVIEW_AVAILABLE);
  }
}

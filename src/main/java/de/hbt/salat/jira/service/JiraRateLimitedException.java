package de.hbt.salat.jira.service;

import java.time.Duration;
import lombok.Getter;
import org.springframework.lang.Nullable;

/**
 * JIRA answered 429 Too Many Requests, also to the one retry (#1597). A state of the other side that Salat cannot
 * mend, not a defect: the run of the replication is skipped, and the next one picks up the changes from the
 * watermark.
 */
@Getter
public class JiraRateLimitedException extends RuntimeException {

  /** what JIRA asked for in {@code Retry-After}, {@code null} where it said nothing readable */
  @Nullable
  private final Duration retryAfter;

  JiraRateLimitedException(@Nullable Duration retryAfter, Throwable cause) {
    super("JIRA rate limit (HTTP 429)" + (retryAfter == null ? "" : ", Retry-After " + retryAfter.toSeconds() + " s"),
        cause);
    this.retryAfter = retryAfter;
  }
}

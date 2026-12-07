package de.hbt.salat.jira.service;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.lang.Nullable;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import de.hbt.salat.common.util.ClockProvider;

/**
 * What every client against a JIRA instance needs, whichever endpoint it talks to: the
 * authenticated {@link RestClient}, endpoint URL assembly, log abbreviation and the answer to a rate
 * limit. The builder is injected rather than created here so that tests can bind a
 * {@code MockRestServiceServer} to it.
 */
@Slf4j
abstract class AbstractJiraRestClient {

  /** The wait before the retry of a rate-limited request when JIRA does not say how long (#1597). */
  static final Duration RATE_LIMIT_WAIT = Duration.ofSeconds(5);

  /**
   * The longest wait before that retry, whatever JIRA asks for (#1597): a run waits on its thread, and the next one
   * comes within the hour anyway.
   */
  static final Duration RATE_LIMIT_MAX_WAIT = Duration.ofSeconds(30);

  /** How a client waits; tests replace it, so that they need not sleep. */
  @FunctionalInterface
  interface Pause {

    void pause(Duration duration) throws InterruptedException;
  }

  private final RestClient.Builder restClientBuilder;
  private Pause pause = duration -> Thread.sleep(duration.toMillis());

  protected AbstractJiraRestClient(RestClient.Builder restClientBuilder) {
    this.restClientBuilder = restClientBuilder;
  }

  /** For tests: waits the given way instead of sleeping. */
  void pauseWith(Pause pause) {
    this.pause = pause;
  }

  /**
   * An authenticated client: HTTP Basic, on Cloud with the account e-mail as user and the API token
   * as password, or on Server a Personal Access Token as bearer token (#1385). Whatever this client
   * writes is authored by that account, which is why a worklog never carries the person who booked.
   */
  protected RestClient clientFor(JiraCredentials credentials) {
    return restClientBuilder.clone()
        .defaultHeader(HttpHeaders.AUTHORIZATION, credentials.authorizationHeader())
        .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
        .build();
  }

  /**
   * Sends a request and answers a rate limit of JIRA (#1597): on 429 Too Many Requests it waits what
   * {@code Retry-After} asks for, {@link #RATE_LIMIT_WAIT} without it and {@link #RATE_LIMIT_MAX_WAIT}
   * at most, and sends it once more. A second 429 is a {@link JiraRateLimitedException}, which no
   * client logs as an error: the run decides what it means.
   */
  protected <T> T rateLimited(Supplier<T> request) {
    try {
      return request.get();
    } catch (HttpClientErrorException.TooManyRequests first) {
      var retryAfter = retryAfterOf(first);
      var wait = retryAfter == null ? RATE_LIMIT_WAIT : min(retryAfter, RATE_LIMIT_MAX_WAIT);
      log.info("JIRA answered 429 Too Many Requests, trying once more in {} s", wait.toSeconds());
      try {
        pause.pause(wait);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new JiraRateLimitedException(retryAfter, first);
      }
      try {
        return request.get();
      } catch (HttpClientErrorException.TooManyRequests second) {
        throw new JiraRateLimitedException(retryAfterOf(second), second);
      }
    }
  }

  /** {@code Retry-After} in seconds or as HTTP date; {@code null} where it is missing or unreadable. */
  @Nullable
  static Duration retryAfterOf(HttpClientErrorException ex) {
    var headers = ex.getResponseHeaders();
    var value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return Duration.ofSeconds(Math.max(0, Long.parseLong(value.trim())));
    } catch (NumberFormatException notSeconds) {
      try {
        var until = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        var duration = Duration.between(ClockProvider.instant(), until);
        return duration.isNegative() ? Duration.ZERO : duration;
      } catch (DateTimeParseException notADate) {
        return null;
      }
    }
  }

  private static Duration min(Duration a, Duration b) {
    return a.compareTo(b) <= 0 ? a : b;
  }

  protected static String endpointUrl(String baseUrl, String path) {
    return (baseUrl.endsWith("/") ? baseUrl : baseUrl + "/") + path;
  }

  protected static String abbreviate(@Nullable String s, int max) {
    if (s == null) return null;
    if (s.length() <= max) return s;
    return s.substring(0, max) + "…";
  }
}

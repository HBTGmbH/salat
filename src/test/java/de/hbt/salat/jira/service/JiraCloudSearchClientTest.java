package de.hbt.salat.jira.service;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static de.hbt.salat.jira.domain.JiraApiFlavor.CLOUD;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

class JiraCloudSearchClientTest {

  private static final String SEARCH_URL = "https://mock.atlassian.net/rest/api/3/search/jql";
  private static final String EMAIL = "service-account@example.com";
  private static final String API_TOKEN = "ATATT3xFfGF0-mock-token";

  private static final List<Logger> LOGGERS = List.of(
      (Logger) LoggerFactory.getLogger(AbstractJiraRestClient.class),
      (Logger) LoggerFactory.getLogger(JiraCloudSearchClient.class));

  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private MockRestServiceServer jira;
  private JiraCloudSearchClient client;

  @BeforeEach
  void setUp() {
    var builder = RestClient.builder();
    jira = MockRestServiceServer.bindTo(builder).build();
    client = new JiraCloudSearchClient(builder);
  }

  @Test
  void testFirstRequestCarriesCredentialsAndQueryButNoPageToken() {
    jira.expect(requestTo(SEARCH_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header(HttpHeaders.AUTHORIZATION, basicAuth(EMAIL, API_TOKEN)))
        .andExpect(jsonPath("$.jql").value("project = MOCK"))
        .andExpect(jsonPath("$.maxResults").value(2))
        .andExpect(jsonPath("$.fields[0]").value("summary"))
        .andExpect(jsonPath("$.fields[1]").value("updated"))
        // sending the token as null is rejected as invalid, so the key must be absent
        .andExpect(jsonPath("$.nextPageToken").doesNotExist())
        .andRespond(withSuccess(page(null, "MOCK-1"), MediaType.APPLICATION_JSON));

    assertEquals(List.of("MOCK-1"), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testSecondPageIsRequestedWithTheTokenOfTheFirst() {
    jira.expect(requestTo(SEARCH_URL))
        .andExpect(jsonPath("$.nextPageToken").doesNotExist())
        .andRespond(withSuccess(page("token-page-2", "MOCK-1", "MOCK-2"), MediaType.APPLICATION_JSON));
    jira.expect(requestTo(SEARCH_URL))
        .andExpect(jsonPath("$.nextPageToken").value("token-page-2"))
        .andRespond(withSuccess(page(null, "MOCK-3"), MediaType.APPLICATION_JSON));

    assertEquals(List.of("MOCK-1", "MOCK-2", "MOCK-3"), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testMissingPageTokenEndsTheIterationWithoutAFurtherRequest() {
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withSuccess(page(null, "MOCK-1"), MediaType.APPLICATION_JSON));

    // a second request would fail as unexpected - only one is registered
    assertEquals(List.of("MOCK-1"), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testRepeatedPageTokenEndsTheIteration() {
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withSuccess(page("stuck", "MOCK-1"), MediaType.APPLICATION_JSON));
    jira.expect(requestTo(SEARCH_URL))
        .andExpect(jsonPath("$.nextPageToken").value("stuck"))
        // JIRA hands back the very token it was given - following it would serve page 1 forever
        .andRespond(withSuccess(page("stuck", "MOCK-1"), MediaType.APPLICATION_JSON));

    assertEquals(List.of("MOCK-1", "MOCK-1"), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testEmptyResultEndsTheIteration() {
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withSuccess(page("token-page-2"), MediaType.APPLICATION_JSON));

    assertEquals(List.of(), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testSearchDoesNotCallJiraBeforeTheIteratorIsAdvanced() {
    // no expectation is registered, so any request would fail as unexpected
    client.search(request());

    jira.verify();
  }

  @Test
  void testFlavorIsCloud() {
    assertEquals(CLOUD, client.flavor());
  }

  @Test
  void testFieldCatalogueIsReadFromTheCloudEndpoint() {
    // Cloud only removed the search endpoint; the field catalogue is still where it was
    jira.expect(requestTo("https://mock.atlassian.net/rest/api/3/field"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header(HttpHeaders.AUTHORIZATION, basicAuth(EMAIL, API_TOKEN)))
        .andRespond(withSuccess("""
            [{"id": "customfield_10123", "name": "Kategorie", "custom": true,
              "schema": {"type": "option",
                         "custom": "com.atlassian.jira.plugin.system.customfieldtypes:select"}}]""",
            MediaType.APPLICATION_JSON));

    var fields = client.listFields(
        new JiraFieldsRequest("https://mock.atlassian.net", JiraCredentials.basic(EMAIL, API_TOKEN)));

    assertEquals(List.of("customfield_10123"), fields.stream().map(JiraField::getId).toList());
    jira.verify();
  }

  /** A rate limit of the other side is answered once more after the time it asks for (#1597). */
  @Test
  void testRateLimitedRequestIsRetriedOnce() {
    client.pauseWith(duration -> { });
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
    jira.expect(requestTo(SEARCH_URL))
        .andExpect(jsonPath("$.nextPageToken").doesNotExist())
        .andRespond(withSuccess(page(null, "MOCK-1"), MediaType.APPLICATION_JSON));

    assertEquals(List.of("MOCK-1"), keys(client.search(request())));
    jira.verify();
  }

  @Test
  void testRetryWaitsWhatRetryAfterAsksForUpToTheLimit() {
    assertEquals(List.of(Duration.ofSeconds(7)), waitsFor("7"));
    assertEquals(List.of(AbstractJiraRestClient.RATE_LIMIT_MAX_WAIT), waitsFor("3600"));
  }

  @Test
  void testRetryWithoutRetryAfterWaitsAShortFixedTime() {
    assertEquals(List.of(AbstractJiraRestClient.RATE_LIMIT_WAIT), waitsFor(null));
  }

  @Test
  void testASecondRateLimitIsARateLimitedRunAndNoErrorInTheLog() {
    var log = captureLog();
    var waits = new ArrayList<Duration>();
    client.pauseWith(waits::add);
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "10"));
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60"));

    var thrown = assertThrows(JiraRateLimitedException.class, () -> keys(client.search(request())));

    assertEquals(Duration.ofSeconds(60), thrown.getRetryAfter());
    assertEquals(List.of(Duration.ofSeconds(10)), waits);
    assertTrue(log.list.stream().noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN)));
    jira.verify();
  }

  @Test
  void testOtherClientErrorsAreNotRetried() {
    jira.expect(requestTo(SEARCH_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

    assertThrows(HttpClientErrorException.Unauthorized.class, () -> keys(client.search(request())));
    jira.verify();
  }

  private List<Duration> waitsFor(String retryAfter) {
    jira.reset();
    var waits = new ArrayList<Duration>();
    client.pauseWith(waits::add);
    var rateLimited = withStatus(HttpStatus.TOO_MANY_REQUESTS);
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(retryAfter == null ? rateLimited : rateLimited.header("Retry-After", retryAfter));
    jira.expect(requestTo(SEARCH_URL))
        .andRespond(withSuccess(page(null, "MOCK-1"), MediaType.APPLICATION_JSON));
    assertEquals(List.of("MOCK-1"), keys(client.search(request())));
    jira.verify();
    return waits;
  }

  private ListAppender<ILoggingEvent> captureLog() {
    log.start();
    LOGGERS.forEach(logger -> logger.addAppender(log));
    return log;
  }

  @AfterEach
  void releaseLog() {
    LOGGERS.forEach(logger -> logger.detachAppender(log));
  }

  private static JiraSearchRequest request() {
    return new JiraSearchRequest("https://mock.atlassian.net", JiraCredentials.basic(EMAIL, API_TOKEN),
        "project = MOCK", List.of("summary", "updated"), 2);
  }

  private static List<String> keys(Iterator<JiraIssue> issues) {
    var keys = new ArrayList<String>();
    while (issues.hasNext()) {
      keys.add(issues.next().getKey());
    }
    return keys;
  }

  /** A search response, with an unknown top-level field as real JIRA responses have them. */
  private static String page(String nextPageToken, String... issueKeys) {
    var issues = new ArrayList<String>();
    for (int i = 0; i < issueKeys.length; i++) {
      issues.add("""
          {"id": "%d", "key": "%s", "fields": {"summary": "Mock Summary"}}"""
          .formatted(1000 + i, issueKeys[i]));
    }
    var token = nextPageToken == null ? "" : "\"nextPageToken\": \"%s\", ".formatted(nextPageToken);
    return "{%s\"isLast\": false, \"issues\": [%s]}".formatted(token, String.join(",", issues));
  }

  private static String basicAuth(String username, String password) {
    return "Basic " + Base64.getEncoder()
        .encodeToString((username + ":" + password).getBytes(UTF_8));
  }
}

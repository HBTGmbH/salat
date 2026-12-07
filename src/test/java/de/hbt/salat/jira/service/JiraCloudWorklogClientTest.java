package de.hbt.salat.jira.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static de.hbt.salat.jira.domain.JiraApiFlavor.CLOUD;

import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class JiraCloudWorklogClientTest {

  private static final String WORKLOGS_URL = "https://mock-jira.com/rest/api/3/issue/MOCK-1/worklog";

  private MockRestServiceServer jira;
  private JiraCloudWorklogClient client;

  @BeforeEach
  void setUp() {
    var builder = RestClient.builder();
    jira = MockRestServiceServer.bindTo(builder).build();
    client = new JiraCloudWorklogClient(builder);
  }

  @Test
  void testFlavorIsCloud() {
    assertThat(client.flavor()).isEqualTo(CLOUD);
  }

  @Test
  void testCreateGoesToTheCloudApiVersion() {
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "?")))
        .andExpect(method(HttpMethod.POST))
        .andExpect(queryParam("adjustEstimate", "leave"))
        .andExpect(queryParam("notifyUsers", "false"))
        .andExpect(jsonPath("$.timeSpentSeconds").value(5400))
        .andRespond(withSuccess("""
            {"id": "20202"}""", MediaType.APPLICATION_JSON));

    var worklogId = client.create(target(), entry(LocalDate.of(2026, 1, 15), 90));

    assertThat(worklogId).isEqualTo("20202");
    jira.verify();
  }

  @Test
  void testTheCommentIsAnAdfDocument() {
    // Cloud rejects a plain string here with a 400 — the comment has to be a document.
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "?")))
        .andExpect(jsonPath("$.comment.type").value("doc"))
        .andExpect(jsonPath("$.comment.version").value(1))
        .andExpect(jsonPath("$.comment.content[0].type").value("paragraph"))
        // #1408: one paragraph, a line per person, joined by hard breaks.
        .andExpect(jsonPath("$.comment.content.length()").value(1))
        .andExpect(jsonPath("$.comment.content[0].content.length()").value(5))
        .andExpect(jsonPath("$.comment.content[0].content[0].type").value("text"))
        .andExpect(jsonPath("$.comment.content[0].content[0].text").value("Von HBT protokollierte Stunden übertragen:"))
        .andExpect(jsonPath("$.comment.content[0].content[1].type").value("hardBreak"))
        .andExpect(jsonPath("$.comment.content[0].content[2].text").value("abc 1h"))
        .andExpect(jsonPath("$.comment.content[0].content[3].type").value("hardBreak"))
        .andExpect(jsonPath("$.comment.content[0].content[4].text").value("xyz 30m"))
        .andRespond(withSuccess("""
            {"id": "20202"}""", MediaType.APPLICATION_JSON));

    client.create(target(), entry(LocalDate.of(2026, 1, 15), 90));

    jira.verify();
  }

  @Test
  void testUpdateAndDeleteAddressTheWorklogById() {
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "/20202?")))
        .andExpect(method(HttpMethod.PUT))
        .andRespond(withSuccess("""
            {"id": "20202"}""", MediaType.APPLICATION_JSON));
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "/20202?")))
        .andExpect(method(HttpMethod.DELETE))
        .andRespond(withStatus(HttpStatus.NO_CONTENT));

    client.update(target(), "20202", entry(LocalDate.of(2026, 1, 15), 120));
    client.delete(target(), "20202");

    jira.verify();
  }

  @Test
  void testAWorklogGoneFromJiraSaysSo() {
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "/20202?")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThatThrownBy(() -> client.delete(target(), "20202"))
        .isInstanceOf(JiraWorklogNotFoundException.class);
  }

  /** The worklogs go to the same JIRA as the search, and answer its rate limit the same way (#1597). */
  @Test
  void testARateLimitedWorklogIsWrittenOnTheRetryAndASecondRateLimitStopsTheSync() {
    client.pauseWith(duration -> { });
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "?")))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "2"));
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "?")))
        .andRespond(withSuccess("""
            {"id": "20202"}""", MediaType.APPLICATION_JSON));
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "/20202?")))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
    jira.expect(requestTo(startsWith(WORKLOGS_URL + "/20202?")))
        .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

    assertThat(client.create(target(), entry(LocalDate.of(2026, 1, 15), 90))).isEqualTo("20202");
    assertThatThrownBy(() -> client.delete(target(), "20202")).isInstanceOf(JiraRateLimitedException.class);
    jira.verify();
  }

  private static JiraWorklogTarget target() {
    return new JiraWorklogTarget("https://mock-jira.com", JiraCredentials.basic("mockUser", "mockPassword"), "MOCK-1");
  }

  /** A worklog of two people, {@code abc} with two thirds of the time and {@code xyz} with the rest. */
  private static JiraWorklogEntry entry(LocalDate workDate, int minutes) {
    return JiraWorklogEntry.of(workDate, Map.of("abc", minutes * 2L / 3, "xyz", minutes - minutes * 2L / 3));
  }
}

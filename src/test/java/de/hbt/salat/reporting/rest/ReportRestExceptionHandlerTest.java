package de.hbt.salat.reporting.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON;
import static de.hbt.salat.common.exception.ErrorCode.AA_NOT_ATHORIZED;
import static de.hbt.salat.common.exception.ErrorCode.AA_REQUIRED;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_EXECUTION_FAILED;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_BY_NAME_REMOVED;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_ID_NOT_FOUND;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_PARAMETERS_MISSING;
import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_PARAMETER_INVALID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.common.exception.BusinessRuleException;
import de.hbt.salat.common.exception.ErrorCode;
import de.hbt.salat.common.exception.ErrorCodeException;
import de.hbt.salat.common.exception.InvalidDataException;
import de.hbt.salat.reporting.service.ReportExecutionFailedException;

class ReportRestExceptionHandlerTest {

  private final ReportRestExceptionHandler handler = new ReportRestExceptionHandler();
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();

  @BeforeEach
  void captureLog() {
    log.start();
    ((Logger) LoggerFactory.getLogger(ReportRestExceptionHandler.class)).addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    ((Logger) LoggerFactory.getLogger(ReportRestExceptionHandler.class)).detachAppender(log);
  }

  @Test
  void anUnknownReportIsNotFound() {
    assertThat(handler.handle(new InvalidDataException(RP_REPORT_ID_NOT_FOUND, "7")).getStatusCode())
        .isEqualTo(NOT_FOUND);
  }

  /** The call by name is gone (#1523) — a request to change, not a missing report. */
  @Test
  void aCallByNameIsABadRequest() {
    assertThat(handler.handle(new InvalidDataException(RP_REPORT_BY_NAME_REMOVED, "reportId")).getStatusCode())
        .isEqualTo(BAD_REQUEST);
  }

  @Test
  void aParameterProblemIsABadRequest() {
    assertThat(handler.handle(new InvalidDataException(RP_REPORT_PARAMETERS_MISSING, "jahr")).getStatusCode())
        .isEqualTo(BAD_REQUEST);
    assertThat(handler.handle(new InvalidDataException(RP_REPORT_PARAMETER_INVALID, "von", "x")).getStatusCode())
        .isEqualTo(BAD_REQUEST);
  }

  /** SQL that fails in the database is a matter of maintaining the report, not of the application (#1598). */
  @Test
  void aBrokenReportIsUnprocessableAndNoErrorOfTheApplication() {
    assertThat(handler.handle(new BusinessRuleException(RP_REPORT_EXECUTION_FAILED, "Kaputt")).getStatusCode())
        .isEqualTo(UNPROCESSABLE_CONTENT);
    assertThat(log.list).noneMatch(event -> event.getLevel() == Level.ERROR);
  }

  @Test
  void aBrokenReportNamesWhatTheDatabaseSaid() {
    var problemDetail = handler.handle(new ReportExecutionFailedException("Kaputt", "Syntax error near 'form'")).getBody();

    assertThat(problemDetail).isNotNull();
    assertThat(problemDetail.getTitle()).isEqualTo("RP-0005");
    assertThat(problemDetail.getProperties())
        .containsEntry("arguments", java.util.List.of("Kaputt"))
        .containsEntry("sqlError", "Syntax error near 'form'");
  }

  @Test
  void anUnmappedCodeIsStillLoggedAsAnError() {
    handler.handle(new BusinessRuleException(ErrorCode.XX_DATA_MISSING));

    assertThat(log.list).anyMatch(event -> event.getLevel() == Level.ERROR);
  }

  @Test
  void missingAuthenticationIsUnauthorizedAndMissingPermissionIsForbidden() {
    assertThat(handler.handle(new AuthorizationException(AA_REQUIRED)).getStatusCode()).isEqualTo(UNAUTHORIZED);
    assertThat(handler.handle(new AuthorizationException(AA_NOT_ATHORIZED)).getStatusCode()).isEqualTo(FORBIDDEN);
  }

  @Test
  void anUnmappedCodeIsAServerErrorRatherThanAWrongPromise() {
    assertThat(handler.handle(new BusinessRuleException(ErrorCode.XX_DATA_MISSING)).getStatusCode())
        .isEqualTo(INTERNAL_SERVER_ERROR);
  }

  @Test
  void theBodyNamesTheCodeAndTheArgumentsACallerNeeds() {
    var response = handler.handle(new InvalidDataException(RP_REPORT_PARAMETERS_MISSING, "jahr, monat"));

    var problemDetail = response.getBody();
    assertThat(problemDetail).isNotNull();
    assertThat(problemDetail.getTitle()).isEqualTo("RP-0003");
    assertThat(problemDetail.getDetail()).isEqualTo(RP_REPORT_PARAMETERS_MISSING.getMessage());
    assertThat(problemDetail.getProperties()).containsEntry("arguments", java.util.List.of("jahr, monat"));
  }

  @Test
  void theAnswerIsAProblemDocumentWhateverTheCallerAccepts() {
    // without an explicit content type a caller asking for text/csv would get a 406 instead of the error
    var response = handler.handle(new InvalidDataException(RP_REPORT_ID_NOT_FOUND, "7"));

    assertThat(response.getHeaders().getContentType()).isEqualTo(APPLICATION_PROBLEM_JSON);
  }

  @Test
  void anExceptionWithoutAMessageIsStillAnswered() {
    var response = handler.handle(new ErrorCodeException(java.util.List.of()));

    assertThat(response.getStatusCode()).isEqualTo(INTERNAL_SERVER_ERROR);
    assertThat(response.getBody()).isNotNull();
  }

}

package de.hbt.salat.reporting.service;

import static de.hbt.salat.common.exception.ErrorCode.RP_REPORT_EXECUTION_FAILED;

import lombok.Getter;
import de.hbt.salat.common.exception.BusinessRuleException;

/**
 * A report whose SQL failed in the database (#1598): a matter of maintaining the report, not an error of the
 * application. It carries what the database said, which the result view shows too (#1570), so that a caller of the
 * API learns it as well.
 */
@Getter
public class ReportExecutionFailedException extends BusinessRuleException {

  /** the message of the database, {@code null} where there was none */
  private final String sqlError;

  public ReportExecutionFailedException(String reportName, String sqlError) {
    super(RP_REPORT_EXECUTION_FAILED, reportName);
    this.sqlError = sqlError;
  }
}

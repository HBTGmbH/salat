package de.hbt.salat.jira.domain;

import java.time.LocalDate;

/**
 * What a manager may write on a replication config (#984).
 *
 * <p>The watermark {@code lastMaxUpdated} is deliberately absent: it is written by the replication
 * itself, and a date entered by hand would permanently skip every ticket updated before it. The one
 * sensible operation on it is resetting it, which is its own service method.
 *
 * @param authMethod how the replication signs in (#1385); a Personal Access Token only on Server
 * @param username the user name for HTTP Basic, ignored with a Personal Access Token
 * @param password the new password or token, or {@code null}/blank to keep the stored one. The form
 *     never shows what is stored, so an empty field means "unchanged", not "clear it".
 * @param customerorderId the customer order the replication applies to (#1322)
 * @param suborderId the suborder it is narrowed to, together with the branch below it, or
 *     {@code null} for the whole order (#1025, #1322)
 * @param additionalFieldNames comma separated JIRA response keys to replicate in addition (#881)
 * @param inheritedFieldNames comma separated response keys resolved along the parent chain (#881)
 * @param excludedTicketKeys issue keys the replication leaves out, as typed (#1630)
 * @param worklogSyncEnabled whether the run writes the booked hours back as worklogs (#1007)
 * @param worklogSyncFrom first day the worklog sync covers; filled with today when the switch is
 *     turned on without one, so switching it on never writes the whole history at once
 * @param worklogSyncInvoiceableOnly whether only bookings on invoiceable suborders are written (#1218)
 */
public record JiraReplicationConfigData(
    String name,
    Long customerorderId,
    Long suborderId,
    String baseUrl,
    JiraApiFlavor apiFlavor,
    JiraAuthMethod authMethod,
    String username,
    String password,
    String jql,
    String parentFieldNames,
    String additionalFieldNames,
    String inheritedFieldNames,
    String excludedTicketKeys,
    Integer pageSize,
    boolean enabled,
    boolean worklogSyncEnabled,
    LocalDate worklogSyncFrom,
    boolean worklogSyncInvoiceableOnly
) {

}

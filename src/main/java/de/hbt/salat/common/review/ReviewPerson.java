package de.hbt.salat.common.review;

/**
 * The person a year review is made for (#1626): by employee, and by login where a module knows
 * people only by their login (the palette, ADR-0031). The login id is {@code null} for a person
 * without one.
 */
public record ReviewPerson(long employeeId, Long salatUserId) {
}

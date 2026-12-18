package de.hbt.salat.dailyreport.domain;

import de.hbt.salat.order.domain.OrderType;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A booking as the year review reads it (#1626): the values its cards count, from one query over
 * every contract of the person in the year - a copy of plain values, no entity leaves the query
 * (ADR-0021).
 *
 * @param day                  the day booked
 * @param created              when the booking was entered
 * @param duration             the time booked
 * @param customerorderId      the customer order booked on
 * @param customerorderSign    its sign
 * @param customerorderDescription its description
 * @param customerId           the customer of the order
 * @param customerShortname    the short name of that customer
 * @param suborderId           the suborder booked on
 * @param orderType            the effective order type ({@code Suborder#getEffectiveOrderType}), {@code null} for a standard order
 * @param taskdescription      the comment of the booking
 * @param dailyWorkingTime     the daily working time of the contract booked on, zero where it has none
 */
public record ReviewBooking(LocalDate day, LocalDateTime created, Duration duration, long customerorderId,
    String customerorderSign, String customerorderDescription, long customerId, String customerShortname,
    long suborderId, OrderType orderType, String taskdescription, Duration dailyWorkingTime) {

  /** Whether the booking is on a standard order: no absence, no standby. */
  public boolean isStandard() {
    return orderType == null || orderType == OrderType.STANDARD;
  }

  public boolean isEnteredOnItsDay() {
    return created != null && created.toLocalDate().equals(day);
  }
}

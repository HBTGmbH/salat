package de.hbt.salat.dailyreport.domain;

/**
 * What everybody booked together in a year (#1626), for the one card of the year review that is the
 * same for everyone: sums over all people, no hours and nothing that points at a person.
 *
 * @param bookings         how many bookings were made on standard orders
 * @param persons          how many people made them
 * @param orders           how many customer orders they were made on
 * @param descriptionChars how many characters of description they carry together
 */
public record CompanyBookingFigures(long bookings, long persons, long orders, long descriptionChars) {
}

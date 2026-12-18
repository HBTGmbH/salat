package de.hbt.salat.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import de.hbt.salat.common.SalatProperties;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** From its day on the review of the configured year and of every earlier one is shown; before, nothing (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewAvailabilityTest {

  private static final LocalDate DAY = LocalDate.parse("2026-12-18");

  @Test
  void nothing_is_shown_before_the_day_and_nothing_without_one() {
    var availability = availability(2026, DAY);

    assertThat(availability.isAvailable(2026, DAY.minusDays(1))).isFalse();
    assertThat(availability.currentYear(DAY.minusDays(1))).isEmpty();
    assertThat(availability(2026, null).isAvailable(2026, DAY)).isFalse();
  }

  @Test
  void from_the_day_on_the_year_and_every_earlier_one_are_shown_but_no_later_one() {
    var availability = availability(2026, DAY);

    assertThat(availability.isAvailable(2026, DAY)).isTrue();
    assertThat(availability.isAvailable(2025, LocalDate.parse("2027-03-01"))).isTrue();
    assertThat(availability.isAvailable(2027, LocalDate.parse("2027-03-01"))).isFalse();
    assertThat(availability.currentYear(LocalDate.parse("2027-03-01"))).contains(2026);
  }

  private static ReviewAvailability availability(int year, LocalDate availableFrom) {
    var properties = new SalatProperties();
    properties.getReview().setYear(year);
    properties.getReview().setAvailableFrom(availableFrom);
    return new ReviewAvailability(properties);
  }
}

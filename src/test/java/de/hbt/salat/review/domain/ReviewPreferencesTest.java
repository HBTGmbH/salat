package de.hbt.salat.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The years seen and notified, read back from the stored JSON whatever width its numbers have (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewPreferencesTest {

  @Test
  void nothing_stored_means_nothing_seen_and_the_default_stores_nothing() {
    var preferences = ReviewPreferences.from(null);

    assertThat(preferences.hasSeen(2026)).isFalse();
    assertThat(preferences.wasNotified(2026)).isFalse();
    assertThat(preferences.toMap()).isEmpty();
  }

  @Test
  void years_round_trip_and_come_back_from_longs_as_well() {
    var stored = ReviewPreferences.from(Map.of("seenYears", List.of(2025L, 2026), "notifiedYears", List.of("x")));

    assertThat(stored.hasSeen(2025)).isTrue();
    assertThat(stored.hasSeen(2026)).isTrue();
    assertThat(stored.notifiedYears()).isEmpty();
    assertThat(stored.withNotified(2026).withSeen(2026).toMap())
        .containsExactly(Map.entry("seenYears", List.of(2025, 2026)), Map.entry("notifiedYears", List.of(2026)));
  }
}

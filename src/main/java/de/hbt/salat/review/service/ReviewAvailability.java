package de.hbt.salat.review.service;

import de.hbt.salat.common.SalatProperties;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * When the year review is shown (#1626): from the configured day on, for the configured year and
 * every earlier one. Before that day nothing of it exists for the person - no page, no menu entry,
 * no hint -, so that a release before the day gives nothing away. A year in the future never
 * exists: its data is not complete.
 */
@Component
@RequiredArgsConstructor
public class ReviewAvailability {

  private final SalatProperties salatProperties;

  /** Whether the review of the year is shown on the day. */
  public boolean isAvailable(int year, LocalDate today) {
    return currentYear(today).filter(current -> year <= current).isPresent();
  }

  /** The year the menu and the hint point to, if any is shown on the day. */
  public Optional<Integer> currentYear(LocalDate today) {
    var review = salatProperties.getReview();
    if (review.getAvailableFrom() == null || today.isBefore(review.getAvailableFrom()) || review.getYear() <= 0) {
      return Optional.empty();
    }
    return Optional.of(review.getYear());
  }
}

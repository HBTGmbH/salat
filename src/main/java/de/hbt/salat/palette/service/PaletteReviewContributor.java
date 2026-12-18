package de.hbt.salat.palette.service;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.palette.domain.PaletteUseDay;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The runs of the command palette in the year as a card of the year review (#1626), with the day the
 * palette was used most. The palette knows people by their login only; a person without one gets no
 * card, and neither does one who never opened it.
 */
@Component
@RequiredArgsConstructor
public class PaletteReviewContributor implements ReviewContributor {

  public static final ReviewCardDefinition PALETTE = new ReviewCardDefinition("palette", 80, "command", "blue");

  private final PaletteUseService paletteUseService;

  @Override
  public List<ReviewCard> cards(ReviewPerson person, int year) {
    if (person.salatUserId() == null) {
      return List.of();
    }
    return card(paletteUseService.getUseDaysOfYear(person.salatUserId(), year)).stream().toList();
  }

  /** The sum of the runs and the busiest day; nothing without a run. */
  static Optional<ReviewCard> card(List<PaletteUseDay> days) {
    if (days.isEmpty()) {
      return Optional.empty();
    }
    long uses = days.stream().mapToLong(PaletteUseDay::uses).sum();
    var busiest = days.stream().max(Comparator.comparingLong(PaletteUseDay::uses)).orElseThrow();
    return Optional.of(ReviewCard.of(PALETTE, List.of(uses), List.of(busiest.uses(), busiest.day())));
  }
}

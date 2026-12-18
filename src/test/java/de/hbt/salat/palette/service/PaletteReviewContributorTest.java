package de.hbt.salat.palette.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.palette.domain.PaletteUseDay;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The runs of the palette in the year as a card (#1626), by login. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class PaletteReviewContributorTest {

  @Test
  void the_card_sums_the_runs_and_names_the_busiest_day() {
    var card = PaletteReviewContributor.card(List.of(
        new PaletteUseDay(11L, LocalDate.parse("2026-10-01"), 3),
        new PaletteUseDay(11L, LocalDate.parse("2026-10-02"), 12),
        new PaletteUseDay(11L, LocalDate.parse("2026-10-03"), 5))).orElseThrow();

    assertThat(card.definition()).isEqualTo(PaletteReviewContributor.PALETTE);
    assertThat(card.headlineArgs()).containsExactly(20L);
    assertThat(card.textArgs()).containsExactly(12L, LocalDate.parse("2026-10-02"));
    assertThat(card.items()).isEmpty();
  }

  @Test
  void without_a_run_or_without_a_login_there_is_no_card() {
    var service = mock(PaletteUseService.class);

    assertThat(PaletteReviewContributor.card(List.of())).isEmpty();
    assertThat(new PaletteReviewContributor(service).cards(new ReviewPerson(1L, null), 2026))
        .extracting(ReviewCard::definition).isEmpty();
    verifyNoInteractions(service);
  }
}

package de.hbt.salat.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.employee.domain.AuthorizedEmployee;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The review is the cards of every module, in their order, for the person of the request alone (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewServiceTest {

  private static final ReviewCardDefinition LATE = new ReviewCardDefinition("late", 20, "x", "blue");
  private static final ReviewCardDefinition EARLY = new ReviewCardDefinition("early", 10, "x", "blue");

  private final AuthorizedEmployee authorizedEmployee = mock(AuthorizedEmployee.class);

  @Test
  void the_cards_of_every_contributor_come_in_the_order_of_their_position_for_the_person_of_the_request() {
    when(authorizedEmployee.getEmployeeId()).thenReturn(7L);
    when(authorizedEmployee.getSalatUserId()).thenReturn(70L);
    var person = new ReviewPerson(7L, 70L);
    ReviewContributor first = (p, year) -> p.equals(person) && year == 2026 ? List.of(card(LATE)) : List.of();
    ReviewContributor second = (p, year) -> List.of(card(EARLY));

    var review = new ReviewService(List.of(first, second), authorizedEmployee).getReviewOfCurrentPerson(2026);

    assertThat(review.year()).isEqualTo(2026);
    assertThat(review.cards()).extracting(ReviewCard::definition).containsExactly(EARLY, LATE);
    assertThat(review.isEmpty()).isFalse();
  }

  @Test
  void a_card_contributed_twice_is_a_fault() {
    when(authorizedEmployee.getEmployeeId()).thenReturn(7L);
    ReviewContributor contributor = (p, year) -> List.of(card(EARLY), card(EARLY));

    assertThatThrownBy(() -> new ReviewService(List.of(contributor), authorizedEmployee).getReviewOfCurrentPerson(2026))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("early");
  }

  @Test
  void a_login_without_a_person_gets_no_review() {
    // Mockito answers a Long with 0, not with null
    when(authorizedEmployee.getEmployeeId()).thenReturn(null);

    assertThatThrownBy(() -> new ReviewService(List.of(), authorizedEmployee).getReviewOfCurrentPerson(2026))
        .isInstanceOf(AuthorizationException.class);
  }

  private static ReviewCard card(ReviewCardDefinition definition) {
    return ReviewCard.of(definition, List.of(), List.of());
  }
}

package de.hbt.salat.common.review;

import java.util.List;

/**
 * Contributes the cards of a module to the personal year review (#1626) - the pattern of
 * {@code AchievementContributor}. Implement it in the module that owns the data and annotate the
 * implementation with {@code @Component}. Declare each card as a {@code public static final}
 * {@link ReviewCardDefinition} of the implementation: the check that every card has its texts reads
 * the constants without Spring.
 *
 * <p>The review module calls it in the request of the person whose review it is, so the contributor
 * reads with that person's rights. It returns only cards the person has data for: a card that would
 * say „0“ is left out, and so is one whose data the module does not have for that year. Own data
 * only - nothing that compares the person with others, and nothing that ADR-0043 keeps out of an
 * achievement: no hours, overtime, invoiced time or sick days.
 */
public interface ReviewContributor {

  List<ReviewCard> cards(ReviewPerson person, int year);
}

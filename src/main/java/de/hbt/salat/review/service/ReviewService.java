package de.hbt.salat.review.service;

import static de.hbt.salat.common.exception.ErrorCode.AA_NOT_ATHORIZED;
import static java.util.Comparator.comparing;

import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.common.exception.AuthorizationException;
import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.employee.domain.AuthorizedEmployee;
import de.hbt.salat.review.domain.Review;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts the year review of the logged-in person together (#1626): whatever the modules contribute
 * through {@link ReviewContributor}, in the order of the cards. Own data only: the review is made for
 * the person of the request, or the one acted as, and for nobody else - there is no review of
 * another person and no ranking.
 *
 * <p>The cards are computed on every call rather than stored: one person, one year, a handful of
 * queries. Two cards of the same key are a fault of the contributors, the pattern of
 * {@code AchievementRegistry}.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
@Authorized(requireUnrestricted = true)
public class ReviewService {

  private final List<ReviewContributor> contributors;
  private final AuthorizedEmployee authorizedEmployee;

  public Review getReviewOfCurrentPerson(int year) {
    var employeeId = authorizedEmployee.getEmployeeId();
    if (employeeId == null) {
      throw new AuthorizationException(AA_NOT_ATHORIZED);
    }
    var person = new ReviewPerson(employeeId, authorizedEmployee.getSalatUserId());
    var cards = contributors.stream()
        .flatMap(contributor -> contributor.cards(person, year).stream())
        .sorted(comparing((ReviewCard card) -> card.definition().position())
            .thenComparing(card -> card.definition().key()))
        .toList();
    var keys = new HashSet<String>();
    for (var card : cards) {
      if (!keys.add(card.definition().key())) {
        throw new IllegalStateException("review card contributed twice: " + card.definition().key());
      }
    }
    return new Review(year, cards);
  }
}

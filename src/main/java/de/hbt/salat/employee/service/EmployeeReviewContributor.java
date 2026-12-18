package de.hbt.salat.employee.service;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.common.util.ClockProvider;
import de.hbt.salat.employee.domain.Tenure;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How long the person has been with the company as the opening card of the year review (#1626):
 * the full years at the end of the year - or today, while the year runs - and the day it all began.
 * Everyone gets it, also in the first year.
 */
@Component
@RequiredArgsConstructor
public class EmployeeReviewContributor implements ReviewContributor {

  public static final ReviewCardDefinition TENURE = new ReviewCardDefinition("tenure", 5, "confetti", "red");

  private final TenureService tenureService;

  @Override
  public List<ReviewCard> cards(ReviewPerson person, int year) {
    var day = LocalDate.of(year, 12, 31);
    var today = ClockProvider.today();
    if (today.isBefore(day)) {
      day = today;
    }
    return card(tenureService.getTenure(person.employeeId()), day).stream().toList();
  }

  /** The full years reached by the day and the first day; nothing for a person whose contracts start later. */
  static Optional<ReviewCard> card(Tenure tenure, LocalDate day) {
    var start = tenure.reachedOn(0).filter(first -> !first.isAfter(day));
    if (start.isEmpty()) {
      return Optional.empty();
    }
    int years = 0;
    while (tenure.reachedOn(years + 1).filter(reached -> !reached.isAfter(day)).isPresent()) {
      years++;
    }
    return Optional.of(ReviewCard.of(TENURE, List.of(years), List.of(years, start.get())));
  }
}

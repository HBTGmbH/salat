package de.hbt.salat.employee.service;

import static org.assertj.core.api.Assertions.assertThat;

import de.hbt.salat.employee.domain.EmploymentSpan;
import de.hbt.salat.employee.domain.Tenure;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The years with the company as a card of the year review (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class EmployeeReviewContributorTest {

  private static final LocalDate END_OF_YEAR = LocalDate.of(2026, 12, 31);

  @Test
  void the_card_counts_the_full_years_by_the_day_and_names_the_first_day() {
    var tenure = Tenure.of(List.of(new EmploymentSpan(1, LocalDate.of(2015, 3, 1), null)), LocalDate.of(2014, 9, 1));

    var card = EmployeeReviewContributor.card(tenure, END_OF_YEAR).orElseThrow();

    assertThat(card.definition()).isEqualTo(EmployeeReviewContributor.TENURE);
    assertThat(card.headlineArgs()).containsExactly(12);
    assertThat(card.textArgs()).containsExactly(12, LocalDate.of(2014, 9, 1));
  }

  @Test
  void the_first_year_counts_as_zero_and_a_start_after_the_day_gives_no_card() {
    var newcomer = Tenure.of(List.of(new EmploymentSpan(2, LocalDate.of(2026, 9, 1), null)), null);
    var later = Tenure.of(List.of(new EmploymentSpan(3, LocalDate.of(2027, 2, 1), null)), null);

    assertThat(EmployeeReviewContributor.card(newcomer, END_OF_YEAR).orElseThrow().headlineArgs()).containsExactly(0);
    assertThat(EmployeeReviewContributor.card(later, END_OF_YEAR)).isEmpty();
  }
}

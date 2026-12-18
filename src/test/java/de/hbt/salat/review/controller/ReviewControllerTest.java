package de.hbt.salat.review.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import de.hbt.salat.common.SalatProperties;
import de.hbt.salat.common.util.ClockProvider;
import de.hbt.salat.review.domain.Review;
import de.hbt.salat.review.service.ReviewAvailability;
import de.hbt.salat.review.service.ReviewNotificationService;
import de.hbt.salat.review.service.ReviewService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Before its day the review does not exist; from then on the page shows it and counts as seen (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewControllerTest {

  private final ReviewService service = mock(ReviewService.class);
  private final ReviewNotificationService notifications = mock(ReviewNotificationService.class);

  @AfterEach
  void resetClock() {
    ClockProvider.reset();
  }

  @Test
  void before_the_day_the_page_answers_404_without_computing_anything() throws Exception {
    today("2026-12-17");

    mvc().perform(get("/review/2026")).andExpect(status().isNotFound());

    verifyNoInteractions(service, notifications);
  }

  @Test
  void a_year_that_is_not_over_answers_404() throws Exception {
    today("2027-02-01");

    mvc().perform(get("/review/2027")).andExpect(status().isNotFound());
  }

  @Test
  void from_the_day_on_the_page_shows_the_review_and_marks_it_seen() throws Exception {
    today("2026-12-18");
    var review = new Review(2026, List.of());
    when(service.getReviewOfCurrentPerson(2026)).thenReturn(review);

    mvc().perform(get("/review/2026")).andExpect(status().isOk())
        .andExpect(view().name("review/review")).andExpect(model().attribute("review", review));

    verify(notifications).markSeenForCurrentPerson(2026);
  }

  @Test
  void closing_the_popup_marks_the_year_seen() throws Exception {
    mvc().perform(post("/review/2026/seen")).andExpect(status().isNoContent());

    verify(notifications).markSeenForCurrentPerson(2026);
  }

  private MockMvc mvc() {
    var properties = new SalatProperties();
    properties.getReview().setYear(2026);
    properties.getReview().setAvailableFrom(LocalDate.parse("2026-12-18"));
    return MockMvcBuilders.standaloneSetup(new ReviewController(service, new ReviewAvailability(properties), notifications))
        .build();
  }

  private static void today(String day) {
    ClockProvider.setClock(Clock.fixed(Instant.parse(day + "T12:00:00Z"), ZoneId.of("Europe/Berlin")));
  }
}

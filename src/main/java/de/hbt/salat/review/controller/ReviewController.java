package de.hbt.salat.review.controller;

import static de.hbt.salat.common.util.DateUtils.today;

import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.review.service.ReviewAvailability;
import de.hbt.salat.review.service.ReviewNotificationService;
import de.hbt.salat.review.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The personal year review (#1626). Before its day, and for a year that is not over, the page does
 * not exist: a 404, as for any unknown address, so that nothing is announced ahead of time.
 */
@Controller
@RequestMapping("/review")
@RequiredArgsConstructor
@Authorized(requireUnrestricted = true)
public class ReviewController {

  private final ReviewService reviewService;
  private final ReviewAvailability availability;
  private final ReviewNotificationService reviewNotificationService;

  /** Whoever opens the review has seen it announced, so the popup has nothing left to say. */
  @GetMapping("/{year}")
  public String review(@PathVariable int year, Model model) {
    if (!availability.isAvailable(year, today())) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    reviewNotificationService.markSeenForCurrentPerson(year);
    model.addAttribute("review", reviewService.getReviewOfCurrentPerson(year));
    return "review/review";
  }

  /** Sent by the popup when it closes, however it is closed. */
  @PostMapping("/{year}/seen")
  @Authorized(requireUnrestricted = true)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void seen(@PathVariable int year) {
    reviewNotificationService.markSeenForCurrentPerson(year);
  }
}

package de.hbt.salat.review.viewhelper;

import static de.hbt.salat.common.util.DateUtils.today;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.review.service.ReviewAvailability;
import de.hbt.salat.review.service.ReviewNotificationService;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.stereotype.Component;

/**
 * What the layout and the review page ask (#1626): whether the menu entry is shown, whether the
 * popup announces the review on this page, and the texts of a card. The texts are resolved here
 * rather than with {@code #{…}} in the template, because the key is the card's and the arguments are
 * a list; {@code ReviewTextsTest} checks that every declared card has them.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReviewViewHelper {

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

  private final ReviewAvailability availability;
  private final ReviewNotificationService reviewNotificationService;
  private final MessageSourceAccessor messages;

  /** The year the menu points to, {@code null} while no review is shown. */
  public Integer getMenuYear() {
    return availability.currentYear(today()).orElse(null);
  }

  /** The year the popup announces on this page, {@code null} when there is nothing to announce. */
  public Integer getPopupYear() {
    try {
      return reviewNotificationService.getUnseenYearForCurrentPerson(today()).orElse(null);
    } catch (RuntimeException e) {
      // the error page renders the layout too, possibly without anybody logged in
      log.debug("No year review to announce", e);
      return null;
    }
  }

  public String title(ReviewCard card) {
    return messages.getMessage(card.definition().titleKey());
  }

  public String headline(ReviewCard card) {
    return messages.getMessage(card.definition().headlineKey(), formatted(card.headlineArgs()));
  }

  public String text(ReviewCard card) {
    return messages.getMessage(card.definition().textKey(), formatted(card.textArgs()));
  }

  /** A date among the arguments is written as on every other page; a number is left to the message's format. */
  private static Object[] formatted(List<Object> args) {
    return args.stream().map(arg -> arg instanceof LocalDate date ? DATE.format(date) : arg).toArray();
  }
}

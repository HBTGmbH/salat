package de.hbt.salat.review.viewhelper;

import static de.hbt.salat.common.util.DateUtils.today;

import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.review.service.ReviewAvailability;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.stereotype.Component;

/**
 * What the layout and the review page ask (#1626): whether the menu entry and the hint are shown,
 * and the texts of a card. The texts are resolved here rather than with {@code #{…}} in the
 * template, because the key is the card's and the arguments are a list; {@code ReviewTextsTest}
 * checks that every declared card has them.
 */
@Component
@RequiredArgsConstructor
public class ReviewViewHelper {

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

  private final ReviewAvailability availability;
  private final MessageSourceAccessor messages;

  /** The year the menu and the hint point to, {@code null} while no review is shown. */
  public Integer getMenuYear() {
    return availability.currentYear(today()).orElse(null);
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

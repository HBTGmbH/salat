package de.hbt.salat.review.domain;

import de.hbt.salat.common.review.ReviewCard;
import java.util.List;

/** The review of one person's year (#1626): the cards the modules contributed, in their order. */
public record Review(int year, List<ReviewCard> cards) {

  public boolean isEmpty() {
    return cards.isEmpty();
  }
}

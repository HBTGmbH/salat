package de.hbt.salat.common.review;

import java.util.List;

/**
 * One card of the year review (#1626): plain values only, the texts come from the message bundles
 * through the card's {@link ReviewCardDefinition}. A date among the arguments is formatted by the
 * review module in the reader's language; everything else is handed to the message as it is.
 *
 * @param definition   which card, and so which texts
 * @param headlineArgs the arguments of the headline, {@code {0}} first
 * @param textArgs     the arguments of the text, {@code {0}} first
 * @param items        the rows under the text - a top list, a list of medals -, empty for none
 */
public record ReviewCard(ReviewCardDefinition definition, List<Object> headlineArgs, List<Object> textArgs,
    List<Item> items) {

  public ReviewCard {
    headlineArgs = List.copyOf(headlineArgs);
    textArgs = List.copyOf(textArgs);
    items = List.copyOf(items);
  }

  public static ReviewCard of(ReviewCardDefinition definition, List<Object> headlineArgs, List<Object> textArgs) {
    return new ReviewCard(definition, headlineArgs, textArgs, List.of());
  }

  /**
   * A row of a card, already in the reader's language: the label, a detail under it, a value at the
   * right, and for a medal its picture - all optional but the label.
   */
  public record Item(String label, String detail, String value, Medal medal) {

    public static Item of(String label, String detail, String value) {
      return new Item(label, detail, value, null);
    }
  }

  /** A medal of the achievements, as {@code achievement/medal} draws it: the pictogram, the material and the plate. */
  public record Medal(String pictogram, String tier, String plate) {
  }
}

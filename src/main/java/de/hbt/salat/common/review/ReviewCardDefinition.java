package de.hbt.salat.common.review;

/**
 * A kind of card of the year review (#1626), declared as a constant of its {@link ReviewContributor}.
 * Its texts stand in the message bundles under {@code main.review.card.<key>}: {@code .title} names
 * the card, {@code .headline} is the one big line, {@code .text} explains it; headline and text take
 * the arguments the card carries.
 *
 * @param key      what the card is recorded and translated under; unique over all modules
 * @param position where the card stands in the review, ascending
 * @param icon     the Tabler icon of the card, without the {@code ti-} prefix
 * @param color    the Tabler colour of the card's tint ({@code blue}, {@code teal}, …)
 */
public record ReviewCardDefinition(String key, int position, String icon, String color) {

  private static final String PREFIX = "main.review.card.";

  public String titleKey() {
    return PREFIX + key + ".title";
  }

  public String headlineKey() {
    return PREFIX + key + ".headline";
  }

  public String textKey() {
    return PREFIX + key + ".text";
  }
}

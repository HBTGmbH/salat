package de.hbt.salat.achievement.domain;

import de.hbt.salat.common.achievement.AchievementDefinition;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.Locale;

/**
 * The number on the plate of a medal (#1501): the year for a yearly achievement (#1512), whose days
 * stand in the text below the medal, the level for every other one - shortened to thousands from
 * 1000 on, so that four digits fit the plate at 64 px: „25“, „1,0K“, „10K“, in the reader's language.
 * Shared by the profile page and the year review (#1626).
 */
public final class MedalPlate {

  /** From here on a number is shortened to thousands. */
  private static final int THOUSAND = 1000;
  /** From here on the thousands lose their decimal: „10K“, not „10,0K“. */
  private static final int TEN_THOUSAND = 10_000;

  private MedalPlate() {
  }

  public static String of(AchievementDefinition definition, int level, LocalDate day, Locale locale) {
    return definition.isYearly() ? String.valueOf(day.getYear()) : of(level, locale);
  }

  public static String of(int value, Locale locale) {
    if (value < THOUSAND) {
      return String.valueOf(value);
    }
    var format = NumberFormat.getNumberInstance(locale);
    int digits = value < TEN_THOUSAND ? 1 : 0;
    format.setMinimumFractionDigits(digits);
    format.setMaximumFractionDigits(digits);
    format.setGroupingUsed(false);
    return format.format(value / (double) THOUSAND) + "K";
  }
}

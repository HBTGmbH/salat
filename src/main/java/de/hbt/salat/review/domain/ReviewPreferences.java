package de.hbt.salat.review.domain;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What a person has been told about the year review (#1626), stored as a section of the preferences:
 * the years whose popup the person has seen, and the years the job has notified the person about.
 * Nothing stored means nothing seen and nothing sent.
 */
public record ReviewPreferences(Set<Integer> seenYears, Set<Integer> notifiedYears) {

  public static final String MODULE_KEY = "review";
  static final String KEY_SEEN = "seenYears";
  static final String KEY_NOTIFIED = "notifiedYears";

  public ReviewPreferences {
    seenYears = Set.copyOf(seenYears);
    notifiedYears = Set.copyOf(notifiedYears);
  }

  public static ReviewPreferences from(Map<String, Object> module) {
    return new ReviewPreferences(years(module, KEY_SEEN), years(module, KEY_NOTIFIED));
  }

  public ReviewPreferences withSeen(int year) {
    var seen = new TreeSet<>(seenYears);
    seen.add(year);
    return new ReviewPreferences(seen, notifiedYears);
  }

  public ReviewPreferences withNotified(int year) {
    var notified = new TreeSet<>(notifiedYears);
    notified.add(year);
    return new ReviewPreferences(seenYears, notified);
  }

  public boolean hasSeen(int year) {
    return seenYears.contains(year);
  }

  public boolean wasNotified(int year) {
    return notifiedYears.contains(year);
  }

  /** Only what is set is stored, so that nothing leaves an empty section behind. */
  public Map<String, Object> toMap() {
    var map = new java.util.LinkedHashMap<String, Object>();
    if (!seenYears.isEmpty()) {
      map.put(KEY_SEEN, List.copyOf(new TreeSet<>(seenYears)));
    }
    if (!notifiedYears.isEmpty()) {
      map.put(KEY_NOTIFIED, List.copyOf(new TreeSet<>(notifiedYears)));
    }
    return map;
  }

  /** The stored JSON comes back as numbers of whatever width; anything else is ignored. */
  private static Set<Integer> years(Map<String, Object> module, String key) {
    var years = new TreeSet<Integer>();
    if (module != null && module.get(key) instanceof Collection<?> values) {
      for (var value : values) {
        if (value instanceof Number number) {
          years.add(number.intValue());
        }
      }
    }
    return years;
  }
}

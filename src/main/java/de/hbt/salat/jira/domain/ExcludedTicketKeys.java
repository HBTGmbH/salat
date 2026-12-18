package de.hbt.salat.jira.domain;

import static de.hbt.salat.common.exception.ErrorCode.JI_REPLICATION_EXCLUDED_KEY_INVALID;

import de.hbt.salat.common.exception.InvalidDataException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The tickets a replication leaves out (#1630), by key: typed into the form separated by commas or
 * line breaks, stored comma separated in upper case without duplicates, the shape of the field lists
 * of the config. The run asks {@link #contains} for every issue it reads, every stored ticket it
 * maintains and every parent reference, and compares in upper case: a key is spelled in capitals in
 * JIRA, but not necessarily by the person typing it.
 */
public final class ExcludedTicketKeys {

  public static final ExcludedTicketKeys NONE = new ExcludedTicketKeys(Set.of());

  /** A JIRA issue key: the project key, a dash and the number. */
  private static final Pattern KEY = Pattern.compile("[A-Z][A-Z0-9_]*-[0-9]+");
  private static final Pattern SEPARATORS = Pattern.compile("[,;\\s]+");

  private final Set<String> keys;

  private ExcludedTicketKeys(Set<String> keys) {
    this.keys = Set.copyOf(keys);
  }

  /** What the config stores, read back; {@code null} or blank means none. */
  public static ExcludedTicketKeys of(String stored) {
    return stored == null || stored.isBlank() ? NONE : new ExcludedTicketKeys(split(stored));
  }

  /**
   * What the form typed, in the shape the config stores: upper case, comma separated, each key once;
   * {@code null} for nothing.
   *
   * @throws InvalidDataException {@code JI-0056} for an entry that is no issue key
   */
  public static String normalise(String typed) {
    if (typed == null || typed.isBlank()) {
      return null;
    }
    var keys = split(typed);
    for (var key : keys) {
      if (!KEY.matcher(key).matches()) {
        throw new InvalidDataException(JI_REPLICATION_EXCLUDED_KEY_INVALID, key);
      }
    }
    return String.join(",", keys);
  }

  public boolean contains(String key) {
    return key != null && keys.contains(key.trim().toUpperCase(Locale.ROOT));
  }

  public boolean isEmpty() {
    return keys.isEmpty();
  }

  public Set<String> keys() {
    return keys;
  }

  private static Set<String> split(String text) {
    var keys = new LinkedHashSet<String>();
    for (var part : SEPARATORS.split(text.trim())) {
      if (!part.isEmpty()) {
        keys.add(part.toUpperCase(Locale.ROOT));
      }
    }
    return keys;
  }
}

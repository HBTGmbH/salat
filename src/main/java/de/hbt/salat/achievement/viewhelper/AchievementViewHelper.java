package de.hbt.salat.achievement.viewhelper;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;

import de.hbt.salat.achievement.domain.AchievementProfile;
import de.hbt.salat.achievement.domain.AchievementQuote;
import de.hbt.salat.achievement.domain.MedalPlate;
import de.hbt.salat.achievement.domain.UnseenAchievement;
import de.hbt.salat.achievement.service.AchievementService;
import de.hbt.salat.common.achievement.AchievementDefinition;
import java.time.LocalDate;
import java.time.Period;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

/**
 * What the layout and the profile page ask about achievements (#1501): the popup on every full page,
 * the number on a medal's plate and how far the next level is.
 */
@Slf4j
@Component
@RequestScope(proxyMode = ScopedProxyMode.TARGET_CLASS)
@RequiredArgsConstructor
public class AchievementViewHelper {

  private final AchievementService achievementService;
  private final MessageSourceAccessor messages;
  private final AchievementQuotes quotes;

  private List<UnseenAchievement> popup;

  /** A nonempty group of reached medals, headed by the achievement's translated name (#1553). */
  public record ReachedGroup(AchievementDefinition definition, List<AchievementProfile.Reached> items) {
  }

  /** Groups the service's chronologically ordered medals, retaining that order inside each type. */
  public List<ReachedGroup> reachedGroups(List<AchievementProfile.Reached> reached) {
    return reached.stream().collect(groupingBy(AchievementProfile.Reached::definition))
        .entrySet().stream()
        .sorted(Map.Entry.comparingByKey(comparing(AchievementDefinition::getPosition)
            .thenComparing(AchievementDefinition::getKey)))
        .map(entry -> new ReachedGroup(entry.getKey(), List.copyOf(entry.getValue())))
        .toList();
  }

  /** Independent of the display order and distinct for a yearly achievement's recurring levels. */
  public String reachedModalId(AchievementProfile.Reached reached) {
    return "achievementReached-" + reached.definition().getKey() + "-" + reached.level() + "-" + reached.achievedOn();
  }

  /**
   * The achievements the popup announces on this page - usually none, found out with a single small
   * query; only when there is something to announce are the achievements read.
   */
  public List<UnseenAchievement> getPopup() {
    if (popup == null) {
      try {
        popup = achievementService.hasUnseenForCurrentPerson() ? achievementService.getUnseenForCurrentPerson() : List.of();
      } catch (RuntimeException e) {
        // the error page renders the layout too, possibly without anybody logged in
        log.debug("No achievements to announce", e);
        popup = List.of();
      }
    }
    return popup;
  }

  /** A quote for a new level, picked at random; {@code null} where the level has none. */
  public AchievementQuote quote(AchievementDefinition definition, int level) {
    return quotes.random(definition.getKey(), level).orElse(null);
  }

  /**
   * The number on the plate of a medal reached - or to be reached - on the day, in the reader's
   * language ({@link MedalPlate}).
   */
  public String plate(AchievementDefinition definition, int level, LocalDate day) {
    return MedalPlate.of(definition, level, day, LocaleContextHolder.getLocale());
  }

  /** The number on a medal's plate: „25“, „1,0K“, „10K“ - in the reader's language. */
  public String plate(int value) {
    return MedalPlate.of(value, LocaleContextHolder.getLocale());
  }

  /** How far the next level is: „noch 4 Jahre 4 Monate“, „noch 37 Aufrufe“ or „noch nicht erreicht“. */
  public String next(AchievementProfile.Next next, LocalDate today) {
    if (next.expectedOn() != null) {
      return remaining(today, next.expectedOn());
    }
    if (next.remaining() != null) {
      return messages.getMessage(next.definition().remainingKey(), new Object[] {next.remaining()});
    }
    return messages.getMessage("main.achievement.next.open");
  }

  /** „noch 4 Jahre 4 Monate“: the time from today until the day, in whole years and months. */
  public String remaining(LocalDate today, LocalDate day) {
    var period = Period.between(today, day);
    if (period.getYears() == 0 && period.getMonths() == 0) {
      return messages.getMessage("main.achievement.remaining.soon");
    }
    String years = period.getYears() > 0
        ? messages.getMessage("main.achievement.remaining.years", new Object[] {period.getYears()}) : null;
    String months = period.getMonths() > 0
        ? messages.getMessage("main.achievement.remaining.months", new Object[] {period.getMonths()}) : null;
    String span = years != null && months != null ? years + " " + months : years != null ? years : months;
    return messages.getMessage("main.achievement.remaining", new Object[] {span});
  }
}

package de.hbt.salat.achievement.service;

import de.hbt.salat.achievement.domain.AchievementProfile;
import de.hbt.salat.achievement.domain.MedalPlate;
import de.hbt.salat.common.review.ReviewCard;
import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import de.hbt.salat.common.review.ReviewPerson;
import de.hbt.salat.common.util.DateUtils;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.stereotype.Component;

/**
 * The medals of the year as a card of the year review (#1626): every level reached in it, in the
 * order it was reached, each with its medal. The own only, as everywhere with achievements (#837).
 */
@Component
@RequiredArgsConstructor
public class AchievementReviewContributor implements ReviewContributor {

  public static final ReviewCardDefinition ACHIEVEMENTS = new ReviewCardDefinition("achievements", 90, "award", "pink");

  private static final String DATE_PATTERN = "dd.MM.yyyy";

  private final AchievementService achievementService;
  private final MessageSourceAccessor messages;

  @Override
  public List<ReviewCard> cards(ReviewPerson person, int year) {
    var reached = achievementService.getReachedInYearOfCurrentPerson(year);
    if (reached.isEmpty()) {
      return List.of();
    }
    var items = reached.stream().map(this::item).toList();
    var latest = reached.getLast();
    return List.of(new ReviewCard(ACHIEVEMENTS, List.of(reached.size()),
        List.of(rank(latest), latest.achievedOn()), items));
  }

  private ReviewCard.Item item(AchievementProfile.Reached reached) {
    var definition = reached.definition();
    var medal = new ReviewCard.Medal(definition.getPictogram(), reached.tier().fileName(),
        MedalPlate.of(definition, reached.level(), reached.achievedOn(), LocaleContextHolder.getLocale()));
    return new ReviewCard.Item(rank(reached), messages.getMessage(definition.titleKey(), new Object[] {reached.level()}),
        DateUtils.format(reached.achievedOn(), DATE_PATTERN), medal);
  }

  private String rank(AchievementProfile.Reached reached) {
    return messages.getMessage(reached.definition().rankKey(reached.level()));
  }
}

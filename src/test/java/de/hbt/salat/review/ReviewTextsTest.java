package de.hbt.salat.review;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import de.hbt.salat.common.review.ReviewCardDefinition;
import de.hbt.salat.common.review.ReviewContributor;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

/**
 * The review page builds the message keys of a card at runtime, which the template check in
 * {@code MessageResourcesConsistencyTest} cannot see (#1626) - the pattern of {@code AchievementTextsTest}:
 * every {@link ReviewContributor} on the class path is read for its constants.
 */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewTextsTest {

  @Test
  void every_contributed_card_has_its_texts_in_both_bundles_and_a_key_of_its_own() throws Exception {
    var definitions = contributedCards();
    assertThat(definitions).isNotEmpty();
    var keys = new HashSet<String>();
    for (var definition : definitions) {
      assertThat(keys.add(definition.key())).as("key contributed twice: " + definition.key()).isTrue();
    }
    for (var bundle : List.of("/de/hbt/salat/web/MessageResources.properties",
        "/de/hbt/salat/web/MessageResources_en.properties")) {
      var properties = new Properties();
      try (Reader reader = new InputStreamReader(getClass().getResourceAsStream(bundle), UTF_8)) {
        properties.load(reader);
      }
      for (var definition : definitions) {
        assertThat(properties).as(bundle)
            .containsKeys(definition.titleKey(), definition.headlineKey(), definition.textKey());
      }
    }
  }

  private static List<ReviewCardDefinition> contributedCards() throws Exception {
    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.addIncludeFilter(new AssignableTypeFilter(ReviewContributor.class));
    var definitions = new ArrayList<ReviewCardDefinition>();
    for (var candidate : scanner.findCandidateComponents("de.hbt.salat")) {
      for (var field : Class.forName(candidate.getBeanClassName()).getFields()) {
        if (Modifier.isStatic(field.getModifiers()) && field.getType() == ReviewCardDefinition.class) {
          definitions.add((ReviewCardDefinition) field.get(null));
        }
      }
    }
    return definitions;
  }
}

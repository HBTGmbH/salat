package de.hbt.salat.notification.viewhelper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import de.hbt.salat.notification.domain.Notification;

/**
 * The parameters of a notification are stored as a JSON array of strings (#1611); the view fills them into the
 * message as they were stored.
 */
@DisplayNameGeneration(ReplaceUnderscores.class)
class NotificationViewHelperTest {

  private final StaticMessageSource messages = new StaticMessageSource();

  NotificationViewHelperTest() {
    messages.addMessage("title", Locale.GERMAN, "{0} an {1}");
    messages.addMessage("description", Locale.GERMAN, "Auftrag {0}");
  }

  @Test
  void the_stored_parameters_fill_title_and_description() {
    var helper = NotificationViewHelper.from(notification("[\"Person A\",\"Grüße \\\"vom\\\" Team\"]", "[\"ABC-12\"]"),
        messages);

    assertThat(helper.title()).isEqualTo("Person A an Grüße \"vom\" Team");
    assertThat(helper.description()).isEqualTo("Auftrag ABC-12");
  }

  @Test
  void without_or_with_unreadable_parameters_the_message_stays_unfilled() {
    assertThat(NotificationViewHelper.from(notification(null, "kein JSON"), messages))
        .satisfies(helper -> {
          assertThat(helper.title()).isEqualTo("{0} an {1}");
          assertThat(helper.description()).isEqualTo("Auftrag {0}");
        });
  }

  private static Notification notification(String titleParams, String descriptionParams) {
    var notification = new Notification();
    notification.setTitleKey("title");
    notification.setTitleParams(titleParams);
    notification.setDescriptionKey("description");
    notification.setDescriptionParams(descriptionParams);
    return notification;
  }
}

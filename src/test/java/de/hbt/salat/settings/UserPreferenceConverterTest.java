package de.hbt.salat.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import de.hbt.salat.settings.domain.UserPreferenceConverter;
import de.hbt.salat.settings.domain.UserPreferenceMap;

@DisplayNameGeneration(ReplaceUnderscores.class)
public class UserPreferenceConverterTest {

  private final UserPreferenceConverter converter = new UserPreferenceConverter();

  @Test
  void should_serialize_map_to_json() {
    UserPreferenceMap map = new UserPreferenceMap(
        Map.of("daily", Map.of("workDayStart", "08:30")));

    String json = converter.convertToDatabaseColumn(map);

    assertThat(json).isNotNull()
        .contains("\"daily\"")
        .contains("\"workDayStart\"");
  }

  @Test
  void should_deserialize_json_to_map() {
    String json = "{\"daily\":{\"workDayStart\":\"08:30\"}}";

    UserPreferenceMap map = converter.convertToEntityAttribute(json);

    assertThat(map.getModule("daily")).containsEntry("workDayStart", "08:30");
  }

  @Test
  void should_roundtrip_serialize_and_deserialize() {
    UserPreferenceMap original = new UserPreferenceMap(
        Map.of("daily", Map.of("workDayStart", "07:15")));

    String json = converter.convertToDatabaseColumn(original);
    UserPreferenceMap deserialized = converter.convertToEntityAttribute(json);

    assertThat(deserialized.getModule("daily")).isEqualTo(original.getModule("daily"));
  }

  @Test
  void should_handle_null_entity_attribute() {
    String json = converter.convertToDatabaseColumn(null);

    assertThat(json).isNull();
  }

  @Test
  void should_handle_null_database_column_as_empty() {
    UserPreferenceMap map = converter.convertToEntityAttribute(null);

    assertThat(map.asRawMap()).isEmpty();
  }

  @Test
  void should_handle_blank_string_as_empty() {
    UserPreferenceMap map = converter.convertToEntityAttribute("   ");

    assertThat(map.asRawMap()).isEmpty();
  }

  @Test
  void should_recover_from_invalid_json() {
    UserPreferenceMap map = converter.convertToEntityAttribute("{invalid json}");

    assertThat(map.asRawMap()).isEmpty();
  }

  @Test
  void should_handle_multiple_modules() {
    UserPreferenceMap original = new UserPreferenceMap(Map.of(
        "daily", Map.of("workDayStart", "09:00"),
        "other", Map.of("someKey", "someValue")));

    String json = converter.convertToDatabaseColumn(original);
    UserPreferenceMap deserialized = converter.convertToEntityAttribute(json);

    assertThat(deserialized.getModule("daily")).containsEntry("workDayStart", "09:00");
    assertThat(deserialized.getModule("other")).containsEntry("someKey", "someValue");
  }

  /** Every kind of value the modules store, in the form the column holds them since before #1611. */
  @Test
  void stored_values_of_every_kind_are_read_as_before() {
    String json = """
        {"beta":{"enabled":["a","b"]},"achievement":{"announce":false},\
        "daily":{"workDayStart":"08:30","considerMandatoryBreak":"true"},"ui":{}}""";

    UserPreferenceMap map = converter.convertToEntityAttribute(json);

    assertThat(map.getModule("beta")).containsEntry("enabled", List.of("a", "b"));
    assertThat(map.getModule("achievement")).containsEntry("announce", false);
    assertThat(map.getModule("daily"))
        .containsEntry("workDayStart", "08:30")
        .containsEntry("considerMandatoryBreak", "true");
    assertThat(map.getModule("ui")).isEmpty();
  }

  /**
   * What is written stays compact JSON, a list in its order, a boolean a boolean — the form older versions read
   * (#1611). One module at a time: the map does not keep the order of its modules.
   */
  @Test
  void what_is_written_keeps_its_form() {
    assertThat(written("beta", Map.of("enabled", List.of("b", "a")))).isEqualTo("{\"beta\":{\"enabled\":[\"b\",\"a\"]}}");
    assertThat(written("achievement", Map.of("announce", false))).isEqualTo("{\"achievement\":{\"announce\":false}}");
    assertThat(written("daily", Map.of("workDayStart", "08:30"))).isEqualTo("{\"daily\":{\"workDayStart\":\"08:30\"}}");
  }

  private String written(String module, Map<String, Object> values) {
    return converter.convertToDatabaseColumn(new UserPreferenceMap(Map.of(module, values)));
  }

  @Test
  void should_return_empty_map_for_missing_module() {
    UserPreferenceMap map = new UserPreferenceMap(Map.of("daily", Map.of("k", "v")));

    assertThat(map.getModule("nonexistent")).isEmpty();
  }

}

package de.hbt.salat.settings.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Converter(autoApply = false)
public class UserPreferenceConverter implements AttributeConverter<UserPreferenceMap, String> {

  private static final TypeReference<Map<String, Map<String, Object>>> MAP_TYPE =
      new TypeReference<>() {};

  /**
   * The modules store strings, lists and booleans only (#1611); Jackson 3 writes them in the form Jackson 2 did, so the
   * defaults are enough.
   */
  private static final JsonMapper objectMapper = JsonMapper.shared();

  @Override
  public String convertToDatabaseColumn(UserPreferenceMap map) {
    if (map == null) {
      return null;
    }
    try {
      return objectMapper.writeValueAsString(map.asRawMap());
    } catch (Exception ex) {
      log.error("Failed to serialize UserPreferenceMap to JSON", ex);
      return null;
    }
  }

  @Override
  public UserPreferenceMap convertToEntityAttribute(String json) {
    if (json == null || json.isBlank()) {
      return UserPreferenceMap.empty();
    }
    try {
      Map<String, Map<String, Object>> raw = objectMapper.readValue(json, MAP_TYPE);
      return new UserPreferenceMap(raw);
    } catch (Exception ex) {
      log.error("Failed to deserialize UserPreferenceMap from JSON: {}", json, ex);
      return UserPreferenceMap.empty();
    }
  }

}

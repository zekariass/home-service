package com.homeservice.api.scheduling.persistence;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * An address as one string value per address-field key, stored as a JSON object of strings, in
 * the order given: {@code {"location": "9.0,38.75", "landmark": "..."}}. The values are personal
 * data; nothing here logs them.
 */
@Converter
class AddressValuesConverter implements AttributeConverter<@Nullable Map<String, String>, @Nullable String> {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TypeReference<LinkedHashMap<String, String>> MAP = new TypeReference<>() {
	};

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable Map<String, String> values) {
		return (values == null) ? null : JSON.writeValueAsString(values);
	}

	@Override
	public @Nullable Map<String, String> convertToEntityAttribute(@Nullable String column) {
		return (column == null) ? null : Collections.unmodifiableMap(JSON.readValue(column, MAP));
	}

}

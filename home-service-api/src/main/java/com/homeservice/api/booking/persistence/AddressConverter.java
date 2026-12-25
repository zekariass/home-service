package com.homeservice.api.booking.persistence;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.core.type.TypeReference;

/**
 * An address as one string value per address-field key, as a JSON object of strings, in the order
 * given. Personal data; nothing here logs it.
 */
@Converter
class AddressConverter implements AttributeConverter<@Nullable Map<String, String>, @Nullable String> {

	private static final TypeReference<LinkedHashMap<String, String>> MAP = new TypeReference<>() {
	};

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable Map<String, String> values) {
		return (values == null) ? null : BookingJson.MAPPER.writeValueAsString(values);
	}

	@Override
	public @Nullable Map<String, String> convertToEntityAttribute(@Nullable String column) {
		return (column == null) ? null : Collections.unmodifiableMap(BookingJson.MAPPER.readValue(column, MAP));
	}

}

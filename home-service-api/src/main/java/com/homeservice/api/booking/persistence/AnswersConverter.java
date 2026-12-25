package com.homeservice.api.booking.persistence;

import org.jspecify.annotations.Nullable;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Form answers as a JSON object. They can be personal data; nothing here logs them. */
@Converter
class AnswersConverter implements AttributeConverter<@Nullable ObjectNode, @Nullable String> {

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable ObjectNode answers) {
		return (answers == null) ? null : BookingJson.MAPPER.writeValueAsString(answers);
	}

	@Override
	public @Nullable ObjectNode convertToEntityAttribute(@Nullable String column) {
		if (column == null) {
			return null;
		}
		JsonNode node = BookingJson.MAPPER.readTree(column);
		return (ObjectNode) node;
	}

}

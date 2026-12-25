package com.homeservice.api.booking.persistence;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.booking.Recipient;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** A recipient as {@code {"type": "CONTACT", "name", "phoneNumber"}} or {@code {"type": "CUSTOMER", "customerId"}}. */
@Converter
class RecipientConverter implements AttributeConverter<@Nullable Recipient, @Nullable String> {

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable Recipient recipient) {
		if (recipient == null) {
			return null;
		}
		ObjectNode json = BookingJson.MAPPER.createObjectNode();
		switch (recipient) {
			case Recipient.Contact contact -> {
				json.put("type", "CONTACT");
				json.put("name", contact.name());
				json.put("phoneNumber", contact.phoneNumber());
			}
			case Recipient.Account account -> {
				json.put("type", "CUSTOMER");
				json.put("customerId", account.customerId().toString());
			}
		}
		return BookingJson.MAPPER.writeValueAsString(json);
	}

	@Override
	public @Nullable Recipient convertToEntityAttribute(@Nullable String column) {
		if (column == null) {
			return null;
		}
		JsonNode json = BookingJson.MAPPER.readTree(column);
		if ("CUSTOMER".equals(json.get("type").asString())) {
			return new Recipient.Account(UUID.fromString(json.get("customerId").asString()));
		}
		return new Recipient.Contact(json.get("name").asString(), json.get("phoneNumber").asString());
	}

}

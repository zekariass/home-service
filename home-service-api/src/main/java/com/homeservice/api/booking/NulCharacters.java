package com.homeservice.api.booking;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/**
 * Refuses text with a NUL character (U+0000): PostgreSQL cannot store one in text, so it would fail
 * the transaction with a server error instead of an answer the caller can correct. Every free text
 * a request takes is checked, with the pointer of where it was found; a pointer never contains the
 * value, and a key with a NUL is reported at its parent.
 */
final class NulCharacters {

	static final String CODE = "invalid";

	private NulCharacters() {
	}

	static boolean in(@Nullable String text) {
		return text != null && text.indexOf('\u0000') >= 0;
	}

	/** Answers by question ID: a NUL in a key, or in any string value, nested ones included. */
	static void checkAnswers(@Nullable JsonNode answers, String pointer, List<InputError> errors) {
		if (answers == null) {
			return;
		}
		for (Map.Entry<String, JsonNode> answer : answers.properties()) {
			if (in(answer.getKey())) {
				errors.add(new InputError(pointer, CODE));
			}
			else if (holdsNul(answer.getValue())) {
				errors.add(new InputError(pointer + "/" + answer.getKey(), CODE));
			}
		}
	}

	/** Address values by field key. */
	static void checkAddress(@Nullable Map<String, String> address, String pointer, List<InputError> errors) {
		if (address == null) {
			return;
		}
		for (Map.Entry<String, String> field : address.entrySet()) {
			if (in(field.getKey())) {
				errors.add(new InputError(pointer, CODE));
			}
			else if (in(field.getValue())) {
				errors.add(new InputError(pointer + "/" + field.getKey(), CODE));
			}
		}
	}

	/** A recipient contact's name and number. */
	static void checkRecipient(@Nullable Recipient recipient, String pointer, List<InputError> errors) {
		if (recipient instanceof Recipient.Contact contact) {
			if (in(contact.name())) {
				errors.add(new InputError(pointer + "/name", CODE));
			}
			if (in(contact.phoneNumber())) {
				errors.add(new InputError(pointer + "/phoneNumber", CODE));
			}
		}
	}

	private static boolean holdsNul(JsonNode value) {
		if (value.isString()) {
			return in(value.stringValue());
		}
		if (value.isArray()) {
			return value.valueStream().anyMatch(NulCharacters::holdsNul);
		}
		if (value.isObject()) {
			return value.properties().stream()
				.anyMatch(entry -> in(entry.getKey()) || holdsNul(entry.getValue()));
		}
		return false;
	}

}

package com.homeservice.api.ledger;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The opaque page cursors (Base64url): the {@code workCompletedAt} and ID of a page's last earning,
 * or the {@code periodStart} of a page's last pay statement.
 */
final class EarningCursor {

	private EarningCursor() {
	}

	record Position(Instant workCompletedAt, UUID id) {

	}

	static String encode(EarningView last) {
		return encode(last.workCompletedAt() + "|" + last.id());
	}

	static String encode(String value) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
	}

	/** @throws EarningInvalidCursorException if the cursor is not one of ours */
	static @Nullable Position position(@Nullable String cursor) {
		String value = decode(cursor);
		if (value == null) {
			return null;
		}
		int bar = value.indexOf('|');
		try {
			if (bar <= 0) {
				throw new EarningInvalidCursorException();
			}
			return new Position(Instant.parse(value.substring(0, bar)), UUID.fromString(value.substring(bar + 1)));
		}
		catch (DateTimeParseException | IllegalArgumentException ex) {
			throw new EarningInvalidCursorException();
		}
	}

	/** @throws EarningInvalidCursorException if the cursor is not Base64url */
	static @Nullable String decode(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException ex) {
			throw new EarningInvalidCursorException();
		}
	}

}

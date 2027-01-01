package com.homeservice.api.training;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Where a page of a staff list ends: its sort key, as {@code part|part|...} in Base64 URL. A cursor
 * that does not decode answers 400 ({@link TrainingInvalidCursorException}).
 */
final class TrainingCursor {

	private TrainingCursor() {
	}

	static String encode(Object... parts) {
		StringBuilder text = new StringBuilder();
		for (Object part : parts) {
			text.append((text.length() == 0) ? "" : "|").append(part);
		}
		return Base64.getUrlEncoder().withoutPadding().encodeToString(text.toString().getBytes(StandardCharsets.UTF_8));
	}

	/** The cursor's parts, or null for no cursor. */
	static @Nullable List<String> decode(@Nullable String cursor, int parts) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			List<String> decoded = List.of(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
				.split("\\|", -1));
			if (decoded.size() != parts) {
				throw new TrainingInvalidCursorException();
			}
			return decoded;
		}
		catch (IllegalArgumentException ex) {
			throw new TrainingInvalidCursorException();
		}
	}

}

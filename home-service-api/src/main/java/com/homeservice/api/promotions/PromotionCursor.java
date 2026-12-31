package com.homeservice.api.promotions;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** The opaque page cursors of the staff lists: the last ID of a page, Base64url. */
final class PromotionCursor {

	private PromotionCursor() {
	}

	static String encode(UUID lastId) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(lastId.toString().getBytes(StandardCharsets.UTF_8));
	}

	/** @throws PromotionInvalidCursorException if the cursor is not one of ours */
	static @Nullable UUID decode(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
		}
		catch (IllegalArgumentException ex) {
			throw new PromotionInvalidCursorException();
		}
	}

}

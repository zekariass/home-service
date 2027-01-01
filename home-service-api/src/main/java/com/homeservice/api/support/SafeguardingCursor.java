package com.homeservice.api.support;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.jspecify.annotations.Nullable;

/** The opaque page cursors of the safeguarding lists: the offset of the next page, Base64url. */
final class SafeguardingCursor {

	private static final String PREFIX = "o:";

	/** Beyond any list this API pages through; a larger offset (a forged cursor) would overflow. */
	static final int MAX_OFFSET = 1_000_000;

	private SafeguardingCursor() {
	}

	static String encode(int offset) {
		return Base64.getUrlEncoder().withoutPadding()
			.encodeToString((PREFIX + offset).getBytes(StandardCharsets.UTF_8));
	}

	/** @throws SafeguardingBadRequestException for a cursor this API did not issue */
	static int decode(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return 0;
		}
		try {
			String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			if (!text.startsWith(PREFIX)) {
				throw new IllegalArgumentException();
			}
			int offset = Integer.parseInt(text.substring(PREFIX.length()));
			if (offset < 0 || offset > MAX_OFFSET) {
				throw new IllegalArgumentException();
			}
			return offset;
		}
		catch (IllegalArgumentException ex) {
			throw new SafeguardingBadRequestException("The cursor is not valid");
		}
	}

}

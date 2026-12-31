package com.homeservice.api.fulfilment.web;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.fulfilment.StaffRatingPage;

/**
 * The opaque {@code listAdminRatings} cursor: the position after a page (its last rating's submission
 * time and ID), base64url. It names no market and no filter: each page re-applies the caller's market
 * and filters, so a cursor reveals nothing a caller cannot list. One this API did not issue is a 400.
 */
final class RatingCursors {

	private RatingCursors() {
	}

	static String encode(StaffRatingPage.Position position) {
		String raw = position.submittedAt().toString() + "|" + position.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
	}

	static StaffRatingPage.@Nullable Position decode(@Nullable String cursor) {
		if (cursor == null) {
			return null;
		}
		try {
			String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			int bar = raw.indexOf('|');
			if (bar < 0) {
				throw new InvalidFulfilmentRequestException();
			}
			return new StaffRatingPage.Position(Instant.parse(raw.substring(0, bar)), UUID.fromString(raw.substring(bar + 1)));
		}
		catch (RuntimeException ex) {
			throw new InvalidFulfilmentRequestException();
		}
	}

}

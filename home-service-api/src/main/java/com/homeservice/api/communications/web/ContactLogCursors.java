package com.homeservice.api.communications.web;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.PagePosition;

/**
 * The opaque cursors of the contact, task and timeline lists: the position after a page (its last
 * item's time and ID), base64url. A cursor names no market, record or filter: each page applies the
 * caller's market and filters again, so it reveals nothing the caller cannot list. One this API did not
 * issue is a 400.
 */
final class ContactLogCursors {

	private ContactLogCursors() {
	}

	static @Nullable String encode(@Nullable PagePosition position) {
		if (position == null) {
			return null;
		}
		String raw = position.at().toString() + "|" + position.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable PagePosition decode(@Nullable String cursor) {
		if (cursor == null) {
			return null;
		}
		try {
			String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			int bar = raw.indexOf('|');
			if (bar < 0) {
				throw new InvalidContactLogRequestException();
			}
			return new PagePosition(Instant.parse(raw.substring(0, bar)), UUID.fromString(raw.substring(bar + 1)));
		}
		catch (RuntimeException ex) {
			throw new InvalidContactLogRequestException();
		}
	}

}

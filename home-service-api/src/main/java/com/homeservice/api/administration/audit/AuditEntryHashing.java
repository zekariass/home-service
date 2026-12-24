package com.homeservice.api.administration.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Computes an audit entry's hash: SHA-256 over a canonical encoding of every stored field except
 * the ID and the entry's own hash, including the previous entry's hash, which is what chains the
 * entries together.
 * <p>
 * The encoding (version 1) is a fixed prefix followed by each field as {@code <length>:<value>;}
 * ({@code ~;} for null), in a fixed order, where the length is the value's size in UTF-8 bytes
 * (not Java's UTF-16 {@code String.length()}), so other languages can verify it. Length prefixes make it unambiguous: no two different
 * entries encode to the same text. Changing the encoding would invalidate every stored hash, so a
 * new encoding needs a new version prefix and a stored version per entry.
 */
final class AuditEntryHashing {

	/** The previous hash of the first entry of every chain. */
	static final String GENESIS_HASH = "0".repeat(64);

	private static final String VERSION_PREFIX = "home-service-audit-v1;";

	private AuditEntryHashing() {
	}

	record HashedContent(String chainKey, long sequence, String previousHash, Instant occurredAt, String actorType,
			String actorId, String action, String targetType, String targetId, @Nullable UUID marketId,
			String details, @Nullable String correlationId) {

	}

	static String hash(HashedContent content) {
		StringBuilder canonical = new StringBuilder(VERSION_PREFIX);
		field(canonical, content.chainKey());
		field(canonical, Long.toString(content.sequence()));
		field(canonical, content.previousHash());
		field(canonical, DateTimeFormatter.ISO_INSTANT.format(content.occurredAt()));
		field(canonical, content.actorType());
		field(canonical, content.actorId());
		field(canonical, content.action());
		field(canonical, content.targetType());
		field(canonical, content.targetId());
		field(canonical, (content.marketId() != null) ? content.marketId().toString() : null);
		field(canonical, content.details());
		field(canonical, content.correlationId());
		return HexFormat.of().formatHex(sha256().digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
	}

	private static void field(StringBuilder canonical, @Nullable String value) {
		if (value == null) {
			canonical.append("~;");
		}
		else {
			canonical.append(value.getBytes(StandardCharsets.UTF_8).length).append(':').append(value).append(';');
		}
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is required by every Java platform", ex);
		}
	}

}

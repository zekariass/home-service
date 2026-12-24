package com.homeservice.api.administration;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A chain position recorded outside the database, for example by a scheduled job that copies
 * {@link AuditChainVerification#anchor()} to object storage or a signed log. Passing it to
 * {@link AuditLog#verifyChain(java.util.UUID, AuditChainAnchor)} detects what the hash chain alone
 * cannot: entries removed from the end of the chain, or the whole chain rewritten from some
 * entry on.
 *
 * @param sequence the position of the anchored entry, at least 1
 * @param hash that entry's hash, 64 lower-case hex digits
 */
public record AuditChainAnchor(long sequence, String hash) {

	private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

	public AuditChainAnchor {
		if (sequence < 1) {
			throw new IllegalArgumentException("Anchor sequence must be at least 1: " + sequence);
		}
		Objects.requireNonNull(hash, "hash");
		if (!HASH.matcher(hash).matches()) {
			throw new IllegalArgumentException("Anchor hash must be 64 lower-case hex digits");
		}
	}

}

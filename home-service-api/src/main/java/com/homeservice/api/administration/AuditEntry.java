package com.homeservice.api.administration;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * An entry of the {@link AuditLog}, as stored.
 *
 * @param id the entry's ID
 * @param chainKey the hash chain it belongs to: its market's ID, or {@code platform}
 * @param sequence its position in that chain, starting at 1
 * @param marketId the market, or {@code null} for a platform-wide action
 * @param actor who did it
 * @param action what was done
 * @param targetType the kind of record it was done to
 * @param targetId that record's ID
 * @param details the redacted details as JSON, exactly as hashed
 * @param correlationId the correlation ID of the request or job, if any
 * @param occurredAt when it was recorded
 * @param previousHash the hash of the previous entry in the chain (64 zeros for the first)
 * @param hash this entry's SHA-256 hash, in lower-case hex
 */
public record AuditEntry(UUID id, String chainKey, long sequence, @Nullable UUID marketId, Actor actor, String action,
		String targetType, String targetId, String details, @Nullable String correlationId, Instant occurredAt,
		String previousHash, String hash) {

}

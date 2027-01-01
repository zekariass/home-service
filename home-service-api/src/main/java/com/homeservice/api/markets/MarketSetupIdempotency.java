package com.homeservice.api.markets;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.homeservice.api.shared.id.UuidV7;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Idempotency-Key handling of the market set-up operations (markets.yaml; the key's pattern is
 * fulfilment.yaml's). A completed call is recorded in its own transaction, after the market row
 * lock (LOCK ORDER), with a SHA-256 of its path and body and the ID of the record it made or
 * changed. A repeated call with the same key and request returns that record as it is now; with
 * another request it is 422 {@code idempotency-key-reused}. A refused or failed call records
 * nothing, so its retry runs again.
 * <p>
 * Two calls with the same key at once: the second waits for the first's market row lock (go-live,
 * creation) or for its record's row or the unique key, fails, and then finds the first's record and
 * returns it. It is never answered with 409 {@code idempotency-request-in-progress}.
 */
@Component
class MarketSetupIdempotency {

	private final JdbcClient jdbc;

	private final Clock clock;

	MarketSetupIdempotency(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** One call: the staff user, the operation, the key and the request's hash. */
	record Claim(UUID staffUserId, String operation, String key, String requestHash) {

	}

	/**
	 * Runs the operation unless the key was used already, and returns the ID of the record it made or
	 * changed. If the operation fails and a call with the same key completed meanwhile, returns that
	 * call's record instead.
	 */
	UUID execute(Claim claim, Supplier<UUID> operation) {
		Optional<UUID> earlier = completed(claim);
		if (earlier.isPresent()) {
			return earlier.get();
		}
		try {
			return operation.get();
		}
		catch (RuntimeException ex) {
			Optional<UUID> concurrent;
			try {
				concurrent = completed(claim);
			}
			catch (RuntimeException reused) {
				ex.addSuppressed(reused);
				throw ex;
			}
			return concurrent.orElseThrow(() -> ex);
		}
	}

	/**
	 * The record of an earlier call with this key, if one completed; inside the operation, after its
	 * market row lock, this sees a call that committed while it waited.
	 * @throws MarketSetupException 422 {@code idempotency-key-reused} for the key with another request
	 */
	Optional<UUID> completed(Claim claim) {
		return this.jdbc.sql("""
				select request_hash, result_id from market_setup_idempotency
				where staff_user_id = :staff and operation = :operation and idempotency_key = :key""")
			.param("staff", claim.staffUserId())
			.param("operation", claim.operation())
			.param("key", claim.key())
			.query((row, number) -> {
				if (!claim.requestHash().equals(row.getString("request_hash"))) {
					throw MarketSetupException.idempotencyKeyReused();
				}
				return row.getObject("result_id", UUID.class);
			})
			.optional();
	}

	/** Records the completed call, in the operation's transaction. */
	void record(Claim claim, UUID resultId, UUID marketId) {
		this.jdbc.sql("""
				insert into market_setup_idempotency
				(id, staff_user_id, operation, idempotency_key, request_hash, result_id, market_id, created_at)
				values (:id, :staff, :operation, :key, :hash, :result, :market, :createdAt)""")
			.param("id", UuidV7.next())
			.param("staff", claim.staffUserId())
			.param("operation", claim.operation())
			.param("key", claim.key())
			.param("hash", claim.requestHash())
			.param("result", resultId)
			.param("market", marketId)
			.param("createdAt", java.sql.Timestamp.from(this.clock.instant()))
			.update();
	}

}

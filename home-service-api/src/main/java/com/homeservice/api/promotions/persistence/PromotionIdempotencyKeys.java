package com.homeservice.api.promotions.persistence;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The Idempotency-Key records of the promotions operations that carry one (promotions.yaml,
 * fulfilment.yaml IdempotencyKey): per market, operation, caller and key, the HMAC fingerprint of
 * the first request and its final answer, the record it created or the refusal it got. Plain SQL,
 * so every statement names the market itself ({@code market_id = :marketId}, the current
 * {@link MarketScope}).
 * <p>
 * Called in the request's own transaction, under the request's advisory lock, so the key and the answer
 * commit together, and a second request with the key waits for the first and gets its answer.
 */
@Component
public class PromotionIdempotencyKeys {

	private final JdbcClient jdbc;

	PromotionIdempotencyKeys(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Serialises the requests with one key until the transaction ends: a retry that arrives while
	 * the first request runs waits for it, then finds its answer.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(String operation, String caller, String key) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:lockKey, 0))")
			.param("lockKey", "promotions.idempotency:" + MarketScope.require() + ":" + operation + ":" + caller + ":" + key)
			.query((rs, row) -> row)
			.list();
	}

	/**
	 * The key's record, if one was stored and has not expired by {@code now}. An expired one is
	 * deleted, so the key can be used afresh.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<StoredKey> find(String operation, String caller, String key, Instant now) {
		UUID marketId = MarketScope.require();
		Optional<StoredKey> stored = this.jdbc.sql("""
				select fingerprint, fingerprint_key_id, result_id, refusal::text as refusal, expires_at
				from promotion_idempotency_keys
				where market_id = :marketId and operation = :operation and caller = :caller and idempotency_key = :key
				for update
				""")
			.param("marketId", marketId)
			.param("operation", operation)
			.param("caller", caller)
			.param("key", key)
			.query((rs, row) -> new StoredKey(rs.getBytes("fingerprint"), rs.getString("fingerprint_key_id"),
					rs.getObject("result_id", UUID.class), rs.getString("refusal"),
					rs.getTimestamp("expires_at").toInstant()))
			.optional();
		if (stored.isPresent() && !stored.get().expiresAt().isAfter(now)) {
			this.jdbc.sql("""
					delete from promotion_idempotency_keys
					where market_id = :marketId and operation = :operation and caller = :caller and idempotency_key = :key
					""")
				.param("marketId", marketId)
				.param("operation", operation)
				.param("caller", caller)
				.param("key", key)
				.update();
			return Optional.empty();
		}
		return stored;
	}

	/**
	 * Stores the key with its first request's answer: the record it created, or its refusal.
	 * @param resultId the record created, or null for a refusal
	 * @param refusal the refusal as JSON, or null for a success
	 * @throws org.springframework.dao.DuplicateKeyException if a concurrent request stored the
	 * same key first (its transaction is then rolled back)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void store(String operation, String caller, String key, byte[] fingerprint, String fingerprintKeyId,
			@Nullable UUID resultId, @Nullable String refusal, Instant now, Instant expiresAt) {
		this.jdbc.sql("""
				insert into promotion_idempotency_keys (id, market_id, operation, caller, idempotency_key, fingerprint,
				    fingerprint_key_id, result_id, refusal, created_at, expires_at)
				values (:id, :marketId, :operation, :caller, :key, :fingerprint, :keyId, :resultId,
				    cast(:refusal as jsonb), :now, :expiresAt)
				""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("operation", operation)
			.param("caller", caller)
			.param("key", key)
			.param("fingerprint", fingerprint)
			.param("keyId", fingerprintKeyId)
			.param("resultId", resultId, Types.OTHER)
			.param("refusal", refusal, Types.VARCHAR)
			.param("now", Timestamp.from(now))
			.param("expiresAt", Timestamp.from(expiresAt))
			.update();
	}

	/** Deletes the current market's keys that expired by {@code now}; returns how many. */
	@Transactional(propagation = Propagation.MANDATORY)
	public int purgeExpired(Instant now) {
		return this.jdbc.sql("delete from promotion_idempotency_keys where market_id = :marketId and expires_at <= :now")
			.param("marketId", MarketScope.require())
			.param("now", Timestamp.from(now))
			.update();
	}

	/**
	 * A stored key: the fingerprint of its first request, the key it was computed with, and that
	 * request's answer, the record it created or its refusal (JSON).
	 */
	public record StoredKey(byte[] fingerprint, String fingerprintKeyId, @Nullable UUID resultId,
			@Nullable String refusal, Instant expiresAt) {

		@Override
		public String toString() {
			return "StoredKey[resultId=" + this.resultId + ", refused=" + (this.refusal != null) + "]";
		}

	}

}

package com.homeservice.api.training.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The Idempotency-Key records of the training operations that carry one (training.yaml "Retries",
 * fulfilment.yaml IdempotencyKey): per market, operation, caller and key, the HMAC fingerprint of
 * the first request and the record it created. Plain SQL, so every statement names the market
 * itself ({@code market_id = :marketId}, the current {@link MarketScope}).
 * <p>
 * Called in the transaction that creates the record: the key is inserted with the record, so a
 * failed request leaves no key behind and its retry runs afresh. Only successful creations are
 * kept, which is enough for these operations: a refused request changed nothing, so running its
 * retry again gives the answer the state calls for.
 */
@Component
public class IdempotencyKeys {

	private final JdbcClient jdbc;

	IdempotencyKeys(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The key's record, if one was stored and has not expired by {@code now}. An expired one is
	 * deleted, so the key can be used afresh.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<StoredKey> find(String operation, String caller, String key, Instant now) {
		UUID marketId = MarketScope.require();
		Optional<StoredKey> stored = this.jdbc.sql("""
				select fingerprint, fingerprint_key_id, result_id, expires_at from training_idempotency_keys
				where market_id = :marketId and operation = :operation and caller = :caller and idempotency_key = :key
				for update
				""")
			.param("marketId", marketId)
			.param("operation", operation)
			.param("caller", caller)
			.param("key", key)
			.query((rs, row) -> new StoredKey(rs.getBytes("fingerprint"), rs.getString("fingerprint_key_id"),
					rs.getObject("result_id", UUID.class), rs.getTimestamp("expires_at").toInstant()))
			.optional();
		if (stored.isPresent() && !stored.get().expiresAt().isAfter(now)) {
			this.jdbc.sql("""
					delete from training_idempotency_keys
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
	 * Stores the key with the record it created.
	 * @throws org.springframework.dao.DuplicateKeyException if a concurrent request stored the
	 * same key first (its transaction is then rolled back)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void store(String operation, String caller, String key, byte[] fingerprint, String fingerprintKeyId,
			UUID resultId, Instant now, Instant expiresAt) {
		this.jdbc.sql("""
				insert into training_idempotency_keys (id, market_id, operation, caller, idempotency_key, fingerprint,
				    fingerprint_key_id, result_id, created_at, expires_at)
				values (:id, :marketId, :operation, :caller, :key, :fingerprint, :keyId, :resultId, :now, :expiresAt)
				""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("operation", operation)
			.param("caller", caller)
			.param("key", key)
			.param("fingerprint", fingerprint)
			.param("keyId", fingerprintKeyId)
			.param("resultId", resultId)
			.param("now", Timestamp.from(now))
			.param("expiresAt", Timestamp.from(expiresAt))
			.update();
	}

	/** A stored key: the fingerprint of its first request, the key it was computed with, and its record. */
	public record StoredKey(byte[] fingerprint, String fingerprintKeyId, UUID resultId, Instant expiresAt) {

		@Override
		public String toString() {
			return "StoredKey[resultId=" + this.resultId + "]";
		}

	}

}

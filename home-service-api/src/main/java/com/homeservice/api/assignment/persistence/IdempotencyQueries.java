package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.instant;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on Idempotency-Keys ({@code assignment_idempotency_keys}; assignment.yaml
 * OFFLINE AND RETRIES). Every statement binds {@code :marketId}.
 */
@Component
public class IdempotencyQueries {

	private final JdbcClient jdbc;

	IdempotencyQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A key: its fingerprint, and the outcome once the first request is done. */
	public record KeyRow(UUID id, String fingerprint, @Nullable Integer responseStatus, @Nullable UUID assignmentId,
			Instant expiresAt) {

	}

	/** The caller's key for the operation, locked, if it exists. */
	public Optional<KeyRow> lock(UUID callerId, String operation, String key) {
		return this.jdbc.sql("""
				select id, fingerprint, response_status, assignment_id, expires_at from assignment_idempotency_keys
				where market_id = :marketId and caller_id = :callerId and operation = :operation
				  and idempotency_key = :key
				for update""")
			.param("marketId", MarketScope.require())
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.query((rs, n) -> new KeyRow(rs.getObject("id", UUID.class), rs.getString("fingerprint"),
					(Integer) rs.getObject("response_status"), rs.getObject("assignment_id", UUID.class),
					instant(rs, "expires_at")))
			.optional();
	}

	/**
	 * Inserts the key IN_PROGRESS.
	 * @return its ID, or empty when a concurrent request inserted it first
	 */
	public Optional<UUID> insert(UUID callerId, String operation, String key, String fingerprint, Instant expiresAt,
			Instant now) {
		UUID id = UuidV7.next();
		int inserted = this.jdbc.sql("""
				insert into assignment_idempotency_keys (id, market_id, caller_id, operation, idempotency_key,
				    fingerprint, state, expires_at, created_at, updated_at)
				values (:id, :marketId, :callerId, :operation, :key, :fingerprint, 'IN_PROGRESS', :expiresAt, :now, :now)
				on conflict (market_id, caller_id, operation, idempotency_key) do nothing""")
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.param("fingerprint", fingerprint)
			.param("expiresAt", at(expiresAt))
			.param("now", at(now))
			.update();
		return (inserted == 1) ? Optional.of(id) : Optional.empty();
	}

	public void complete(UUID id, int status, UUID assignmentId, Instant now) {
		this.jdbc.sql("""
				update assignment_idempotency_keys set state = 'DONE', response_status = :status,
				    assignment_id = :assignmentId, updated_at = :now
				where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("status", status)
			.param("assignmentId", assignmentId)
			.param("now", at(now))
			.update();
	}

	public void delete(UUID id) {
		this.jdbc.sql("delete from assignment_idempotency_keys where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.update();
	}

}

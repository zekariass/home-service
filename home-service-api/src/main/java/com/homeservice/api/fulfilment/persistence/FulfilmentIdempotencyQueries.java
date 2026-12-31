package com.homeservice.api.fulfilment.persistence;

import static com.homeservice.api.fulfilment.persistence.FulfilmentQueries.at;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on Idempotency-Keys ({@code fulfilment_idempotency_keys}; assignment.yaml
 * OFFLINE AND RETRIES). Every statement binds {@code :marketId}.
 */
@Component
public class FulfilmentIdempotencyQueries {

	private final JdbcClient jdbc;

	FulfilmentIdempotencyQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * A key: its fingerprint, the attempt that runs or ran it, and its outcome once the first
	 * request is done.
	 * @param problemErrors a refusal's input errors as JSON (pointers and codes), or null
	 */
	public record KeyRow(UUID id, String fingerprint, String state, UUID attempt, @Nullable Integer responseStatus,
			@Nullable UUID occurrenceId, @Nullable String problemType, @Nullable String problemTitle,
			@Nullable String problemErrors, Instant expiresAt, Instant updatedAt) {

		public boolean done() {
			return "DONE".equals(this.state);
		}

	}

	/** The caller's key for the operation, locked, if it exists. */
	public Optional<KeyRow> lock(UUID callerId, String operation, String key) {
		return this.jdbc.sql("""
				select id, fingerprint, state, attempt, response_status, occurrence_id, problem_type, problem_title,
				    problem_errors::text as problem_errors, expires_at, updated_at
				from fulfilment_idempotency_keys
				where market_id = :marketId and caller_id = :callerId and operation = :operation
				  and idempotency_key = :key
				for update""")
			.param("marketId", MarketScope.require())
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.query((rs, n) -> new KeyRow(rs.getObject("id", UUID.class), rs.getString("fingerprint"),
					rs.getString("state"), rs.getObject("attempt", UUID.class), (Integer) rs.getObject("response_status"),
					rs.getObject("occurrence_id", UUID.class), rs.getString("problem_type"),
					rs.getString("problem_title"), rs.getString("problem_errors"), instant(rs, "expires_at"),
					instant(rs, "updated_at")))
			.optional();
	}

	/**
	 * Inserts the key IN_PROGRESS under an attempt.
	 * @return its ID, or empty when a concurrent request inserted it first
	 */
	public Optional<UUID> insert(UUID callerId, String operation, String key, String fingerprint, UUID attempt,
			Instant expiresAt, Instant now) {
		UUID id = UuidV7.next();
		int inserted = this.jdbc.sql("""
				insert into fulfilment_idempotency_keys (id, market_id, caller_id, operation, idempotency_key,
				    fingerprint, state, attempt, expires_at, created_at, updated_at)
				values (:id, :marketId, :callerId, :operation, :key, :fingerprint, 'IN_PROGRESS', :attempt, :expiresAt,
				    :now, :now)
				on conflict (market_id, caller_id, operation, idempotency_key) do nothing""")
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.param("fingerprint", fingerprint)
			.param("attempt", attempt)
			.param("expiresAt", at(expiresAt))
			.param("now", at(now))
			.update();
		return (inserted == 1) ? Optional.of(id) : Optional.empty();
	}

	/** Gives an IN_PROGRESS key whose lease ran out to a new attempt. The caller holds its lock. */
	public void takeOver(UUID id, UUID attempt, Instant now) {
		this.jdbc.sql("""
				update fulfilment_idempotency_keys set attempt = :attempt, updated_at = :now
				where market_id = :marketId and id = :id and state = 'IN_PROGRESS'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("attempt", attempt)
			.param("now", at(now))
			.update();
	}

	/**
	 * Keeps a success as the key's outcome, if the key is still IN_PROGRESS under this attempt.
	 * @return whether it was
	 */
	public boolean complete(UUID id, UUID attempt, int status, UUID occurrenceId, Instant now) {
		return this.jdbc.sql("""
				update fulfilment_idempotency_keys set state = 'DONE', response_status = :status,
				    occurrence_id = :occurrenceId, updated_at = :now
				where market_id = :marketId and id = :id and attempt = :attempt and state = 'IN_PROGRESS'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("attempt", attempt)
			.param("status", status)
			.param("occurrenceId", occurrenceId)
			.param("now", at(now))
			.update() == 1;
	}

	/**
	 * Keeps a refusal as the key's outcome, if the key is still IN_PROGRESS under this attempt.
	 * @param errors its input errors as JSON (pointers and codes only), or null
	 */
	public void refuse(UUID id, UUID attempt, int status, String type, String title, @Nullable String errors,
			Instant now) {
		this.jdbc.sql("""
				update fulfilment_idempotency_keys set state = 'DONE', response_status = :status,
				    problem_type = :type, problem_title = :title, problem_errors = cast(:errors as jsonb),
				    updated_at = :now
				where market_id = :marketId and id = :id and attempt = :attempt and state = 'IN_PROGRESS'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("attempt", attempt)
			.param("status", status)
			.param("type", type)
			.param("title", title)
			.param("errors", errors)
			.param("now", at(now))
			.update();
	}

	/** Forgets an IN_PROGRESS key of this attempt, so its retry is decided afresh. */
	public void forget(UUID id, UUID attempt) {
		this.jdbc.sql("""
				delete from fulfilment_idempotency_keys
				where market_id = :marketId and id = :id and attempt = :attempt and state = 'IN_PROGRESS'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("attempt", attempt)
			.update();
	}

	public void delete(UUID id) {
		this.jdbc.sql("delete from fulfilment_idempotency_keys where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.update();
	}

	/**
	 * Deletes the market's keys that expired by {@code now}, whatever their state.
	 * @return how many
	 */
	public int purgeExpired(Instant now) {
		return this.jdbc
			.sql("delete from fulfilment_idempotency_keys where market_id = :marketId and expires_at <= :now")
			.param("marketId", MarketScope.require())
			.param("now", at(now))
			.update();
	}

	private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
		return rs.getObject(column, java.time.OffsetDateTime.class).toInstant();
	}

}

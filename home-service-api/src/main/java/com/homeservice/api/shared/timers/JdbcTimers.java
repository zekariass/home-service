package com.homeservice.api.shared.timers;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.json.JsonMapper;

/** {@link Timers} on the {@code shared_timer} table. */
class JdbcTimers implements Timers {

	private final JdbcClient jdbc;

	private final Clock clock;

	private final JsonMapper jsonMapper;

	private final int maxPayloadBytes;

	private final RowMapper<Timer> rowMapper;

	JdbcTimers(JdbcClient jdbc, Clock clock, JsonMapper jsonMapper, RowMapper<Timer> rowMapper, int maxPayloadBytes) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.jsonMapper = jsonMapper;
		this.rowMapper = rowMapper;
		this.maxPayloadBytes = maxPayloadBytes;
	}

	@Override
	@Transactional
	public Timer schedule(TimerRequest request) {
		String payload = jsonMapper.writeValueAsString(request.payload());
		if (payload.getBytes(StandardCharsets.UTF_8).length > maxPayloadBytes) {
			throw new IllegalArgumentException("timer payload is larger than " + maxPayloadBytes + " bytes");
		}
		Instant now = clock.instant();
		UUID id = UuidV7.next();
		Optional<UUID> inserted = jdbc.sql("""
				INSERT INTO shared_timer (id, target_type, target_id, action, market_id, payload, idempotency_key,
				  due_at, status, attempts, next_attempt_at, created_at)
				VALUES (:id, :targetType, :targetId, :action, :marketId, CAST(:payload AS jsonb), :idempotencyKey,
				  :dueAt, 'SCHEDULED', 0, :dueAt, :now)
				ON CONFLICT (idempotency_key) DO NOTHING
				RETURNING id
				""")
			.param("id", id)
			.param("targetType", request.target().type())
			.param("targetId", request.target().id())
			.param("action", request.action())
			.param("marketId", MarketScope.current().orElse(null))
			.param("payload", payload)
			.param("idempotencyKey", request.idempotencyKey())
			.param("dueAt", timestamp(request.dueAt()))
			.param("now", timestamp(now))
			.query(UUID.class)
			.optional();
		if (inserted.isPresent()) {
			return find(inserted.get()).orElseThrow();
		}
		// The idempotency key is taken: the request is a repeat of that timer, or a mistake.
		Timer existing = jdbc.sql("SELECT * FROM shared_timer WHERE idempotency_key = :key")
			.param("key", request.idempotencyKey())
			.query(rowMapper)
			.single();
		if (!existing.target().equals(request.target()) || !existing.action().equals(request.action())
				|| !existing.dueAt().equals(request.dueAt())) {
			throw new TimerKeyConflictException(request, existing);
		}
		return existing;
	}

	@Override
	@Transactional
	public Timer reschedule(UUID timerId, Instant dueAt) {
		Instant due = TimerRequest.storedPrecision(dueAt);
		int updated = jdbc.sql("""
				UPDATE shared_timer SET status = 'SCHEDULED', due_at = :dueAt, next_attempt_at = :dueAt, attempts = 0,
				  last_error = NULL, cancelled_at = NULL, locked_by = NULL, locked_until = NULL
				WHERE id = :id AND status IN ('SCHEDULED', 'CANCELLED', 'DEAD')
				""")
			.param("dueAt", timestamp(due))
			.param("id", timerId)
			.update();
		if (updated == 0) {
			Timer current = find(timerId)
				.orElseThrow(() -> new IllegalArgumentException("no timer " + timerId));
			throw new IllegalStateException("timer " + timerId + " is " + current.status()
					+ " and cannot be rescheduled; schedule a new timer with a new idempotency key");
		}
		return find(timerId).orElseThrow();
	}

	@Override
	@Transactional
	public boolean cancel(UUID timerId) {
		return jdbc.sql("""
				UPDATE shared_timer SET status = 'CANCELLED', cancelled_at = :now, locked_by = NULL, locked_until = NULL
				WHERE id = :id AND status = 'SCHEDULED'
				""")
			.param("now", timestamp(clock.instant()))
			.param("id", timerId)
			.update() == 1;
	}

	@Override
	@Transactional
	public int cancel(TimerTarget target, String action) {
		return jdbc.sql("""
				UPDATE shared_timer SET status = 'CANCELLED', cancelled_at = :now, locked_by = NULL, locked_until = NULL
				WHERE target_type = :targetType AND target_id = :targetId AND action = :action AND status = 'SCHEDULED'
				""")
			.param("now", timestamp(clock.instant()))
			.param("targetType", target.type())
			.param("targetId", target.id())
			.param("action", action)
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Timer> find(UUID timerId) {
		return jdbc.sql("SELECT * FROM shared_timer WHERE id = :id").param("id", timerId).query(rowMapper).optional();
	}

	@Override
	@Transactional(readOnly = true)
	public List<Timer> findByTarget(TimerTarget target) {
		return jdbc.sql("""
				SELECT * FROM shared_timer WHERE target_type = :targetType AND target_id = :targetId
				ORDER BY due_at, created_at
				""")
			.param("targetType", target.type())
			.param("targetId", target.id())
			.query(rowMapper)
			.list();
	}

	@Override
	@Transactional(readOnly = true)
	public List<Timer> findDue(Instant asOf, int limit) {
		return jdbc.sql("""
				SELECT * FROM shared_timer WHERE status = 'SCHEDULED' AND next_attempt_at <= :asOf
				ORDER BY next_attempt_at LIMIT :limit
				""")
			.param("asOf", timestamp(asOf))
			.param("limit", limit)
			.query(rowMapper)
			.list();
	}

}

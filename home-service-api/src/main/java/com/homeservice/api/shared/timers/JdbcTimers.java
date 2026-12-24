package com.homeservice.api.shared.timers;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.json.JsonMapper;

/**
 * {@link Timers} on the {@code shared_timer} table. One instance is the market view, the other its
 * {@link #platformWide() platform-wide view}; every query carries the view's {@code market_id}
 * condition itself, because JDBC queries are not scoped by Hibernate (AGENTS.md section 6).
 * Transactions are programmatic, so the platform-wide view, which is not a Spring bean, has them
 * too.
 */
class JdbcTimers implements Timers {

	private final JdbcClient jdbc;

	private final Clock clock;

	private final JsonMapper jsonMapper;

	private final int maxPayloadBytes;

	private final RowMapper<Timer> rowMapper;

	private final TransactionTemplate writes;

	private final TransactionTemplate reads;

	/** Whether this is the platform-wide view (timers with no market). */
	private final boolean platform;

	private final JdbcTimers platformWide;

	JdbcTimers(JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock, JsonMapper jsonMapper,
			RowMapper<Timer> rowMapper, int maxPayloadBytes) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.jsonMapper = jsonMapper;
		this.rowMapper = rowMapper;
		this.maxPayloadBytes = maxPayloadBytes;
		this.writes = new TransactionTemplate(transactionManager);
		this.reads = new TransactionTemplate(transactionManager);
		this.reads.setReadOnly(true);
		this.platform = false;
		this.platformWide = new JdbcTimers(this);
	}

	/** The platform-wide view of {@code market}. */
	private JdbcTimers(JdbcTimers market) {
		this.jdbc = market.jdbc;
		this.clock = market.clock;
		this.jsonMapper = market.jsonMapper;
		this.rowMapper = market.rowMapper;
		this.maxPayloadBytes = market.maxPayloadBytes;
		this.writes = market.writes;
		this.reads = market.reads;
		this.platform = true;
		this.platformWide = this;
	}

	@Override
	public Timers platformWide() {
		return platformWide;
	}

	@Override
	public Timer schedule(TimerRequest request) {
		UUID marketId = market();
		String payload = jsonMapper.writeValueAsString(request.payload());
		if (payload.getBytes(StandardCharsets.UTF_8).length > maxPayloadBytes) {
			throw new IllegalArgumentException("timer payload is larger than " + maxPayloadBytes + " bytes");
		}
		return write(status -> {
			Optional<UUID> inserted = jdbc.sql("""
					INSERT INTO shared_timer (id, target_type, target_id, action, market_id, payload, idempotency_key,
					  due_at, status, attempts, next_attempt_at, created_at)
					VALUES (:id, :targetType, :targetId, :action, :marketId, CAST(:payload AS jsonb), :idempotencyKey,
					  :dueAt, 'SCHEDULED', 0, :dueAt, :now)
					ON CONFLICT (idempotency_key) DO NOTHING
					RETURNING id
					""")
				.param("id", UuidV7.next())
				.param("targetType", request.target().type())
				.param("targetId", request.target().id())
				.param("action", request.action())
				.param("marketId", marketId)
				.param("payload", payload)
				.param("idempotencyKey", request.idempotencyKey())
				.param("dueAt", timestamp(request.dueAt()))
				.param("now", timestamp(clock.instant()))
				.query(UUID.class)
				.optional();
			if (inserted.isPresent()) {
				return find(inserted.get()).orElseThrow();
			}
			// The idempotency key is taken: the request is a repeat of that timer, or a mistake. Keys
			// are unique across markets, so a key used in another market is a conflict too.
			Timer existing = jdbc.sql("SELECT * FROM shared_timer WHERE idempotency_key = :key")
				.param("key", request.idempotencyKey())
				.query(rowMapper)
				.single();
			if (!Objects.equals(existing.marketId(), marketId) || !existing.target().equals(request.target())
					|| !existing.action().equals(request.action()) || !existing.dueAt().equals(request.dueAt())) {
				throw new TimerKeyConflictException(request, existing);
			}
			return existing;
		});
	}

	@Override
	public Timer reschedule(UUID timerId, Instant dueAt) {
		UUID marketId = market();
		Instant due = TimerRequest.storedPrecision(dueAt);
		return write(status -> {
			int updated = jdbc.sql("""
					UPDATE shared_timer SET status = 'SCHEDULED', due_at = :dueAt, next_attempt_at = :dueAt, attempts = 0,
					  last_error = NULL, cancelled_at = NULL, locked_by = NULL, locked_until = NULL
					WHERE id = :id AND %s AND status IN ('SCHEDULED', 'CANCELLED', 'DEAD')
					""".formatted(inView()))
				.param("dueAt", timestamp(due))
				.param("id", timerId)
				.param("marketId", marketId)
				.update();
			if (updated == 0) {
				Timer current = find(timerId).orElseThrow(() -> new IllegalArgumentException("no timer " + timerId));
				throw new IllegalStateException("timer " + timerId + " is " + current.status()
						+ " and cannot be rescheduled; schedule a new timer with a new idempotency key");
			}
			return find(timerId).orElseThrow();
		});
	}

	@Override
	public boolean cancel(UUID timerId) {
		UUID marketId = market();
		return write(status -> jdbc.sql("""
				UPDATE shared_timer SET status = 'CANCELLED', cancelled_at = :now, locked_by = NULL, locked_until = NULL
				WHERE id = :id AND %s AND status = 'SCHEDULED'
				""".formatted(inView()))
			.param("now", timestamp(clock.instant()))
			.param("id", timerId)
			.param("marketId", marketId)
			.update() == 1);
	}

	@Override
	public int cancel(TimerTarget target, String action) {
		UUID marketId = market();
		return write(status -> jdbc.sql("""
				UPDATE shared_timer SET status = 'CANCELLED', cancelled_at = :now, locked_by = NULL, locked_until = NULL
				WHERE target_type = :targetType AND target_id = :targetId AND action = :action AND %s
				  AND status = 'SCHEDULED'
				""".formatted(inView()))
			.param("now", timestamp(clock.instant()))
			.param("targetType", target.type())
			.param("targetId", target.id())
			.param("action", action)
			.param("marketId", marketId)
			.update());
	}

	@Override
	public Optional<Timer> find(UUID timerId) {
		UUID marketId = market();
		return read(status -> jdbc.sql("SELECT * FROM shared_timer WHERE id = :id AND " + inView())
			.param("id", timerId)
			.param("marketId", marketId)
			.query(rowMapper)
			.optional());
	}

	@Override
	public List<Timer> findByTarget(TimerTarget target) {
		UUID marketId = market();
		return read(status -> jdbc.sql("""
				SELECT * FROM shared_timer WHERE target_type = :targetType AND target_id = :targetId AND %s
				ORDER BY due_at, created_at
				""".formatted(inView()))
			.param("targetType", target.type())
			.param("targetId", target.id())
			.param("marketId", marketId)
			.query(rowMapper)
			.list());
	}

	@Override
	public List<Timer> findDue(Instant asOf, int limit) {
		UUID marketId = market();
		return read(status -> jdbc.sql("""
				SELECT * FROM shared_timer WHERE status = 'SCHEDULED' AND next_attempt_at <= :asOf AND %s
				ORDER BY next_attempt_at LIMIT :limit
				""".formatted(inView()))
			.param("asOf", timestamp(asOf))
			.param("limit", limit)
			.param("marketId", marketId)
			.query(rowMapper)
			.list());
	}

	/**
	 * The market this view works in: the current one (failing fast without one), or none for the
	 * platform-wide view.
	 */
	private @Nullable UUID market() {
		return platform ? null : MarketScope.require();
	}

	/** The {@code market_id} condition of this view; binds {@code :marketId} in the market view. */
	private String inView() {
		return platform ? "market_id IS NULL" : "market_id = :marketId";
	}

	private <T> T write(TransactionCallback<T> work) {
		return Objects.requireNonNull(writes.execute(work));
	}

	private <T> T read(TransactionCallback<T> work) {
		return Objects.requireNonNull(reads.execute(work));
	}

}

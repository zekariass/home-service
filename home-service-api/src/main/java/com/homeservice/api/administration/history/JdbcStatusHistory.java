package com.homeservice.api.administration.history;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryConflictException;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * {@link StatusHistory} on the append-only {@code status_history} table. Plain SQL rather than JPA
 * (Design §15.3): rows are only ever inserted and read, never loaded as entities and changed.
 */
@Service
class JdbcStatusHistory implements StatusHistory {

	/** The logging MDC key set by the shared web layer's correlation ID filter. */
	static final String CORRELATION_ID_MDC_KEY = "correlationId";

	private static final String COLUMNS = """
			id, record_type, record_id, market_id, record_seq, previous_status, new_status, event, actor_type, actor_id,
			source, reason, correlation_id, occurred_at, recorded_at""";

	private final JdbcClient jdbc;

	private final Clock clock;

	JdbcStatusHistory(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public StatusHistoryEntry recordTransition(StatusChange change) {
		Objects.requireNonNull(change, "change");
		requireCurrentMarket(change.marketId());
		Optional<LastEntry> last = this.jdbc.sql("""
				select record_seq, new_status from status_history
				where market_id = :marketId and record_type = :recordType and record_id = :recordId
				order by record_seq desc limit 1""")
			.param("marketId", change.marketId())
			.param("recordType", change.recordType())
			.param("recordId", change.recordId())
			.query((rs, rowNum) -> new LastEntry(rs.getLong("record_seq"), rs.getString("new_status")))
			.optional();
		if (last.isEmpty() && change.previousStatus() != null) {
			// Never a race: a record and its created entry commit together, so this is a caller bug
			// (a missing created entry, or a different record type), not a conflict to retry.
			throw new IllegalStateException(message(change, "it has no recorded history, so its first entry must be "
					+ "its initial status (no previous status), but this transition starts from " + change.previousStatus()));
		}
		if (last.isPresent() && !last.get().status().equals(change.previousStatus())) {
			throw conflict(change, "its last recorded status is %s, but this transition starts from %s"
				.formatted(last.get().status(), change.previousStatus()));
		}
		long sequence = last.map(entry -> entry.sequence() + 1).orElse(1L);
		try {
			return this.jdbc.sql("""
					insert into status_history (id, market_id, record_type, record_id, record_seq, previous_status,
					  new_status, event, actor_type, actor_id, source, reason, correlation_id, occurred_at, recorded_at)
					values (:id, :marketId, :recordType, :recordId, :sequence, :previousStatus,
					  :newStatus, :event, :actorType, :actorId, :source, :reason, :correlationId, :occurredAt, :recordedAt)
					returning\s""" + COLUMNS)
				.param("id", UuidV7.next())
				.param("marketId", change.marketId())
				.param("recordType", change.recordType())
				.param("recordId", change.recordId())
				.param("sequence", sequence)
				.param("previousStatus", change.previousStatus())
				.param("newStatus", change.newStatus())
				.param("event", change.event())
				.param("actorType", change.actor().type().name())
				.param("actorId", change.actor().id())
				.param("source", change.source())
				.param("reason", change.reason())
				.param("correlationId", MDC.get(CORRELATION_ID_MDC_KEY))
				.param("occurredAt", utc(change.occurredAt()))
				.param("recordedAt", utc(this.clock.instant()))
				.query(JdbcStatusHistory::entry)
				.single();
		}
		catch (DuplicateKeyException concurrent) {
			// Another transaction recorded entry `sequence` of this record after we read its history.
			throw new StatusHistoryConflictException(change.recordType(), change.recordId(),
					message(change, "another transaction recorded a transition of it at the same time"), concurrent);
		}
	}

	private static StatusHistoryConflictException conflict(StatusChange change, String why) {
		return new StatusHistoryConflictException(change.recordType(), change.recordId(), message(change, why));
	}

	private static String message(StatusChange change, String why) {
		return "Status history of %s %s is out of step: %s".formatted(change.recordType(), change.recordId(), why);
	}

	@Override
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> timeline(UUID marketId, String recordType, UUID recordId) {
		requireCurrentMarket(marketId);
		return this.jdbc.sql("select " + COLUMNS + """
				 from status_history
				where market_id = :marketId and record_type = :recordType and record_id = :recordId
				order by record_seq""")
			.param("marketId", marketId)
			.param("recordType", recordType)
			.param("recordId", recordId)
			.query(JdbcStatusHistory::entry)
			.list();
	}

	/**
	 * Published services work in the caller's market scope (AGENTS.md section 6) and never enter
	 * one, so the market a caller passes must be the current market. JdbcClient queries are not
	 * scoped by Hibernate, so this check and the {@code market_id} filter are what scope them.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no
	 * current market
	 * @throws IllegalStateException if {@code marketId} is not the current market
	 */
	private static void requireCurrentMarket(UUID marketId) {
		UUID current = MarketScope.require();
		if (!current.equals(marketId)) {
			throw new IllegalStateException(
					"Market %s is not the current market %s: enter its MarketScope before the transaction starts"
						.formatted(marketId, current));
		}
	}

	/** PostgreSQL keeps microseconds; truncating first makes what is returned equal what is stored. */
	private static OffsetDateTime utc(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
	}

	private static StatusHistoryEntry entry(ResultSet rs, int rowNum) throws SQLException {
		return new StatusHistoryEntry(rs.getObject("id", UUID.class), rs.getString("record_type"),
				rs.getObject("record_id", UUID.class), rs.getObject("market_id", UUID.class), rs.getLong("record_seq"),
				rs.getString("previous_status"), rs.getString("new_status"), rs.getString("event"),
				new Actor(ActorType.valueOf(rs.getString("actor_type")), rs.getString("actor_id")),
				rs.getString("source"), rs.getString("reason"), rs.getString("correlation_id"),
				instant(rs, "occurred_at"), instant(rs, "recorded_at"));
	}

	private record LastEntry(long sequence, String status) {

	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		@Nullable OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return Objects.requireNonNull(value, column).toInstant();
	}

}

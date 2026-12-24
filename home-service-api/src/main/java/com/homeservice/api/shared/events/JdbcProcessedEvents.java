package com.homeservice.api.shared.events;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link ProcessedEvents} on the {@code shared_processed_event} table. */
class JdbcProcessedEvents implements ProcessedEvents {

	private final JdbcClient jdbc;

	private final Clock clock;

	JdbcProcessedEvents(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean processOnce(String consumer, UUID eventId, Runnable sideEffects) {
		if (consumer.isBlank()) {
			throw new IllegalArgumentException("consumer must not be blank");
		}
		// A concurrent insert of the same key blocks here until the other transaction ends: if it
		// committed, this one inserts nothing and skips; if it rolled back, this one goes ahead.
		int inserted = jdbc.sql("""
				INSERT INTO shared_processed_event (consumer, event_id, processed_at) VALUES (:consumer, :eventId, :now)
				ON CONFLICT (consumer, event_id) DO NOTHING
				""")
			.param("consumer", consumer)
			.param("eventId", eventId)
			.param("now", timestamp(clock.instant()))
			.update();
		if (inserted == 0) {
			return false;
		}
		sideEffects.run();
		return true;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isProcessed(String consumer, UUID eventId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM shared_processed_event WHERE consumer = :consumer AND event_id = :eventId)")
			.param("consumer", consumer)
			.param("eventId", eventId)
			.query(Boolean.class)
			.single();
	}

	/** Deletes records older than {@code retention}, and returns how many. */
	@Transactional
	int deleteOlderThan(Duration retention) {
		return jdbc.sql("DELETE FROM shared_processed_event WHERE processed_at < :cutoff")
			.param("cutoff", timestamp(clock.instant().minus(retention)))
			.update();
	}

}

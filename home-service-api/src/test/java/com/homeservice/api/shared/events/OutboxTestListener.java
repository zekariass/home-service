package com.homeservice.api.shared.events;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.shared.market.MarketScope;

/**
 * Listens to {@link OutboxTestEvent}s and {@link OutboxPlatformTestEvent}s the way another module does, and records what happened.
 * Test-only bean, found by component scanning of the test classpath.
 */
@Component
public class OutboxTestListener {

	static final String CONSUMER = "test.outbox-listener";

	private final ProcessedEvents processedEvents;

	private final JdbcClient jdbc;

	private final Map<UUID, AtomicInteger> deliveries = new ConcurrentHashMap<>();

	private final Map<UUID, AtomicInteger> sideEffects = new ConcurrentHashMap<>();

	private final Map<UUID, Boolean> committedAtDelivery = new ConcurrentHashMap<>();

	private final Map<UUID, AtomicInteger> failuresToSimulate = new ConcurrentHashMap<>();

	private final Map<UUID, Optional<UUID>> marketAtDelivery = new ConcurrentHashMap<>();

	private final Map<UUID, Boolean> transactionAtDelivery = new ConcurrentHashMap<>();

	OutboxTestListener(ProcessedEvents processedEvents, JdbcClient jdbc) {
		this.processedEvents = processedEvents;
		this.jdbc = jdbc;
	}

	@ApplicationModuleListener
	void on(OutboxPlatformTestEvent event) {
		deliveries.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet();
		marketAtDelivery.put(event.eventId(), MarketScope.current());
		transactionAtDelivery.put(event.eventId(), TransactionSynchronizationManager.isActualTransactionActive());
		processedEvents.processOnce(CONSUMER, event,
				() -> sideEffects.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet());
	}

	@ApplicationModuleListener
	void on(OutboxTestEvent event) {
		deliveries.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet();
		marketAtDelivery.put(event.eventId(), MarketScope.current());
		transactionAtDelivery.put(event.eventId(), TransactionSynchronizationManager.isActualTransactionActive());
		// This runs on another thread and connection, so it sees only committed data: the
		// publication row is visible only if the publishing transaction has committed.
		committedAtDelivery.put(event.eventId(), publicationRows(event.eventId()) > 0);
		AtomicInteger failures = failuresToSimulate.get(event.eventId());
		if (failures != null && failures.getAndDecrement() > 0) {
			throw new IllegalStateException("simulated listener failure");
		}
		processedEvents.processOnce(CONSUMER, event,
				() -> sideEffects.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet());
	}

	void failNextDeliveries(UUID eventId, int times) {
		failuresToSimulate.put(eventId, new AtomicInteger(times));
	}

	Optional<UUID> marketAtDelivery(UUID eventId) {
		return marketAtDelivery.getOrDefault(eventId, Optional.empty());
	}

	boolean transactionAtDelivery(UUID eventId) {
		return transactionAtDelivery.getOrDefault(eventId, false);
	}

	int deliveries(UUID eventId) {
		AtomicInteger count = deliveries.get(eventId);
		return count == null ? 0 : count.get();
	}

	int sideEffects(UUID eventId) {
		AtomicInteger count = sideEffects.get(eventId);
		return count == null ? 0 : count.get();
	}

	boolean committedAtDelivery(UUID eventId) {
		return committedAtDelivery.getOrDefault(eventId, false);
	}

	int publicationRows(UUID eventId) {
		return jdbc.sql("SELECT count(*) FROM event_publication WHERE serialized_event LIKE :pattern")
			.param("pattern", "%" + eventId + "%")
			.query(Integer.class)
			.single();
	}

}

package com.homeservice.api.shared.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * The transactional outbox (Design §15.8): events are stored with the publishing transaction,
 * delivered after it commits, never delivered for a rollback, retried when a listener fails, and
 * a redelivery's side effects run once.
 */
@IntegrationTest
class OutboxIntegrationTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	@Autowired
	OutboxTestPublisher publisher;

	@Autowired
	OutboxTestListener listener;

	@Autowired
	FailedEventPublications failedPublications;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MeterRegistry meterRegistry;

	@Test
	void eventIsDeliveredAfterTheTransactionCommits() {
		OutboxTestEvent event = OutboxTestEvent.create();

		publisher.publish(event);

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(event.eventId())).isEqualTo("COMPLETED"));
		assertThat(listener.deliveries(event.eventId())).isEqualTo(1);
		assertThat(listener.sideEffects(event.eventId())).isEqualTo(1);
		assertThat(listener.committedAtDelivery(event.eventId()))
			.as("the listener ran only after the publishing transaction committed")
			.isTrue();
	}

	@Test
	void listenerRunsInTheEventsMarketInsideItsTransaction() {
		UUID market = UuidV7.next();
		OutboxTestEvent scoped = OutboxTestEvent.inMarket(market);
		OutboxPlatformTestEvent platformWide = OutboxPlatformTestEvent.create();

		// Published from a request in another market: the listener follows the event, not the publisher.
		MarketScope.run(UuidV7.next(), () -> publisher.publish(scoped));
		publisher.publish(platformWide);

		await().atMost(TIMEOUT).untilAsserted(() -> {
			assertThat(status(scoped.eventId())).isEqualTo("COMPLETED");
			assertThat(status(platformWide.eventId())).isEqualTo("COMPLETED");
		});
		// The scope was entered before the listener's transaction; entering it inside would have thrown.
		assertThat(listener.marketAtDelivery(scoped.eventId())).contains(market);
		assertThat(listener.transactionAtDelivery(scoped.eventId())).isTrue();
		assertThat(listener.marketAtDelivery(platformWide.eventId())).isEmpty();
		assertThat(listener.transactionAtDelivery(platformWide.eventId())).isTrue();
	}

	@Test
	void eventIsNotDeliveredWhenTheTransactionRollsBack() {
		OutboxTestEvent rolledBack = OutboxTestEvent.create();

		assertThatExceptionOfType(OutboxTestPublisher.SimulatedFailure.class)
			.isThrownBy(() -> publisher.publishAndFail(rolledBack));

		// Nothing was stored, so nothing can be delivered later either (not even after a restart).
		assertThat(listener.publicationRows(rolledBack.eventId())).isZero();
		// A later event is delivered; the rolled-back one still is not.
		OutboxTestEvent later = OutboxTestEvent.create();
		publisher.publish(later);
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(later.eventId())).isEqualTo("COMPLETED"));
		assertThat(listener.deliveries(rolledBack.eventId())).isZero();
	}

	@Test
	void eventIsKeptAndDeliveredAgainWhenTheListenerFails() {
		OutboxTestEvent event = OutboxTestEvent.create();
		listener.failNextDeliveries(event.eventId(), 1);

		publisher.publish(event);

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(event.eventId())).isEqualTo("FAILED"));
		assertThat(listener.sideEffects(event.eventId())).isZero();
		assertThat(meterRegistry.get("homeservice.events.failed").gauge().value()).isGreaterThanOrEqualTo(1.0);

		// Resubmitted from a thread with no market scope: the listener still runs in the event's market.
		failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO));

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(event.eventId())).isEqualTo("COMPLETED"));
		assertThat(listener.deliveries(event.eventId())).isEqualTo(2);
		assertThat(listener.sideEffects(event.eventId())).isEqualTo(1);
		assertThat(listener.marketAtDelivery(event.eventId())).contains(event.marketId());
		assertThat(listener.transactionAtDelivery(event.eventId())).isTrue();
	}

	@Test
	void redeliveredEventRunsItsSideEffectsOnce() {
		OutboxTestEvent event = OutboxTestEvent.create();
		publisher.publish(event);
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(event.eventId())).isEqualTo("COMPLETED"));

		// Make the registry deliver it again, as it does after a crash or a stale publication.
		jdbc.sql("""
				UPDATE event_publication SET status = 'FAILED', completion_date = NULL
				WHERE serialized_event LIKE :pattern
				""").param("pattern", "%" + event.eventId() + "%").update();
		failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO));

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(listener.deliveries(event.eventId())).isEqualTo(2));
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(event.eventId())).isEqualTo("COMPLETED"));
		assertThat(listener.sideEffects(event.eventId())).isEqualTo(1);
	}

	private String status(UUID eventId) {
		return jdbc.sql("SELECT status FROM event_publication WHERE serialized_event LIKE :pattern")
			.param("pattern", "%" + eventId + "%")
			.query(String.class)
			.optional()
			.orElse("NONE");
	}

}

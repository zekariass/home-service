package com.homeservice.api.shared.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import com.homeservice.api.shared.work.RetryPolicy;

/** Failed publications are resubmitted with exponential backoff, not every minute. */
class EventPublicationHousekeepingTests {

	private static final RetryPolicy BACKOFF = new RetryPolicy(Integer.MAX_VALUE, Duration.ofMinutes(1),
			Duration.ofHours(1), 2.0);

	private static final Instant LAST_DELIVERY = Instant.parse("2026-12-24T10:00:00Z");

	@Test
	void waitsLongerAfterEachFailedAttempt() {
		assertThat(due(1, Duration.ofSeconds(59))).isFalse();
		assertThat(due(1, Duration.ofMinutes(1))).isTrue();
		assertThat(due(3, Duration.ofMinutes(3))).isFalse();
		assertThat(due(3, Duration.ofMinutes(4))).isTrue();
		assertThat(due(10, Duration.ofMinutes(59))).isFalse();
		assertThat(due(10, Duration.ofHours(1))).isTrue();
	}

	@Test
	void retriesSpanMoreThanAThirtyMinuteOutageBeforeTheDefaultAbandonLimit() {
		// spring.modulith.events.resubmission.abandon-after-attempts is 15 in application.yaml.
		Duration retrying = Duration.ZERO;
		for (int failedAttempts = 1; failedAttempts < 15; failedAttempts++) {
			retrying = retrying.plus(BACKOFF.backoffAfter(failedAttempts));
		}
		assertThat(retrying).isGreaterThan(Duration.ofHours(8));
	}

	@Test
	void readsUpToTheConfiguredBatchOfFailedPublications() {
		EventsProperties properties = new EventsProperties();
		properties.setResubmitBatchSize(750);
		EventPublicationHousekeeping housekeeping = new EventPublicationHousekeeping(
				mock(FailedEventPublications.class), mock(CompletedEventPublications.class),
				mock(JdbcProcessedEvents.class), properties, Clock.systemUTC());

		ResubmissionOptions options = housekeeping.resubmissionOptions(LAST_DELIVERY);

		// Spring Modulith reads min(maxInFlight, batchSize) rows before the backoff filter; its default
		// batch of 100 would let 100 not-yet-due publications hold back every newer one.
		assertThat(options.getBatchSize()).isEqualTo(750);
		assertThat(options.getMaxInFlight()).isGreaterThanOrEqualTo(750);
		assertThat(options.getMinAge()).isZero();
	}

	private static boolean due(int completionAttempts, Duration sinceLastDelivery) {
		EventPublication publication = mock(EventPublication.class);
		when(publication.getCompletionAttempts()).thenReturn(completionAttempts);
		when(publication.getLastPublicationDate()).thenReturn(LAST_DELIVERY);
		return EventPublicationHousekeeping.isDueForResubmission(publication, LAST_DELIVERY.plus(sinceLastDelivery),
				BACKOFF);
	}

}

package com.homeservice.api.shared.events;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;

import com.homeservice.api.shared.work.RetryPolicy;

/**
 * Keeps the outbox moving and bounded: resubmits failed publications (a listener threw, or the
 * staleness monitor gave up waiting for it) with exponential backoff, and purges old completed
 * publications and processed-event records. Spring Modulith marks a publication
 * {@code ABANDONED} after {@code spring.modulith.events.resubmission.abandon-after-attempts}
 * failed attempts; with the illustrative defaults that is about nine hours of retrying, so a
 * dependency outage of half an hour or more is survived.
 * <p>
 * This is infrastructure housekeeping, not a business deadline, so it uses {@code @Scheduled}.
 * Every instance runs it; a publication resubmitted by two instances at once is delivered twice,
 * which idempotent consumers ({@link ProcessedEvents}) absorb.
 */
class EventPublicationHousekeeping {

	private static final Logger log = LoggerFactory.getLogger(EventPublicationHousekeeping.class);

	private final FailedEventPublications failedPublications;

	private final CompletedEventPublications completedPublications;

	private final JdbcProcessedEvents processedEvents;

	private final EventsProperties properties;

	private final Clock clock;

	private final RetryPolicy backoff;

	EventPublicationHousekeeping(FailedEventPublications failedPublications,
			CompletedEventPublications completedPublications, JdbcProcessedEvents processedEvents,
			EventsProperties properties, Clock clock) {
		this.failedPublications = failedPublications;
		this.completedPublications = completedPublications;
		this.processedEvents = processedEvents;
		this.properties = properties;
		this.clock = clock;
		// Abandoning is Spring Modulith's job, so only the backoff part of the policy is used here.
		this.backoff = new RetryPolicy(Integer.MAX_VALUE, properties.getResubmitInitialBackoff(),
				properties.getResubmitMaxBackoff(), properties.getResubmitMultiplier());
	}

	@Scheduled(fixedDelayString = "${homeservice.events.resubmit-interval:PT1M}",
			initialDelayString = "${homeservice.events.resubmit-interval:PT1M}")
	void resubmitFailedPublications() {
		if (!properties.isHousekeepingEnabled()) {
			return;
		}
		Instant now = clock.instant();
		failedPublications.resubmit(ResubmissionOptions.defaults()
			.withMinAge(Duration.ZERO)
			.withFilter(publication -> isDueForResubmission(publication, now, backoff)));
	}

	/**
	 * Whether a failed publication has waited long enough: its last delivery (the original
	 * publication or the last resubmission) plus the backoff for the attempts made so far.
	 */
	static boolean isDueForResubmission(EventPublication publication, Instant now, RetryPolicy backoff) {
		int attempts = Math.max(1, publication.getCompletionAttempts());
		return !publication.getLastPublicationDate().plus(backoff.backoffAfter(attempts)).isAfter(now);
	}

	@Scheduled(fixedDelayString = "${homeservice.events.purge-interval:PT1H}",
			initialDelayString = "${homeservice.events.purge-interval:PT1H}")
	void purge() {
		if (!properties.isHousekeepingEnabled()) {
			return;
		}
		completedPublications.deletePublicationsOlderThan(properties.getCompletedRetention());
		int deleted = processedEvents.deleteOlderThan(properties.getProcessedRetention());
		log.debug("Purged completed event publications and {} processed-event records", deleted);
	}

}

package com.homeservice.api.shared.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Keeps the outbox moving and bounded: resubmits failed publications (a listener threw, or the
 * staleness monitor gave up waiting for it) and purges old completed publications and
 * processed-event records.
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

	EventPublicationHousekeeping(FailedEventPublications failedPublications,
			CompletedEventPublications completedPublications, JdbcProcessedEvents processedEvents,
			EventsProperties properties) {
		this.failedPublications = failedPublications;
		this.completedPublications = completedPublications;
		this.processedEvents = processedEvents;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${homeservice.events.resubmit-interval:PT1M}",
			initialDelayString = "${homeservice.events.resubmit-interval:PT1M}")
	void resubmitFailedPublications() {
		if (!properties.isHousekeepingEnabled()) {
			return;
		}
		failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(properties.getResubmitMinAge()));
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

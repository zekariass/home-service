package com.homeservice.api.fulfilment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.OccurrenceTeamChanged;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Fulfilment's reactions to scheduling's and assignment's events (fulfilment.yaml, VISIT-DAY
 * TRANSITIONS and CONCURRENCY). Each runs in the event's market, in its own transaction, recorded with
 * {@link ProcessedEvents}. Fulfilment's own transitions (DEPART to MISSED) are ignored: their
 * transaction already changed the visit.
 */
@Component
class VisitListeners {

	static final String OCCURRENCE_CONSUMER = "fulfilment.occurrence-status";

	static final String TEAM_CONSUMER = "fulfilment.occurrence-team";

	private final ProcessedEvents processed;

	private final VisitRecords records;

	VisitListeners(ProcessedEvents processed, VisitRecords records) {
		this.processed = processed;
		this.records = records;
	}

	@ApplicationModuleListener
	void on(OccurrenceStatusChanged event) {
		Runnable work;
		if (event.to() == OccurrenceStatus.PROVIDER_CONFIRMED && event.from() == OccurrenceStatus.SCHEDULED) {
			work = () -> this.records.open(event.occurrenceId());
		}
		else if (VisitRecords.CLOSED.contains(event.to())) {
			work = () -> this.records.close(event.occurrenceId());
		}
		else if (event.to() == OccurrenceStatus.SCHEDULED) {
			work = () -> this.records.touch(event.occurrenceId());
		}
		else {
			return;
		}
		this.processed.processOnce(OCCURRENCE_CONSUMER, event, work);
	}

	@ApplicationModuleListener
	void on(OccurrenceTeamChanged event) {
		this.processed.processOnce(TEAM_CONSUMER, event, () -> this.records.touch(event.occurrenceId()));
	}

}

package com.homeservice.api.fulfilment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.OccurrenceTeamChanged;
import com.homeservice.api.scheduling.agreement.ChangeRequestKind;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatusChanged;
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

	static final String LATE_CANCELLATION_CONSUMER = "fulfilment.late-cancellation";

	static final String NO_ACCESS_CHARGE_CONSUMER = "fulfilment.no-access-charge";

	static final String VISIT_EARNINGS_CONSUMER = "fulfilment.visit-earnings";

	private final ProcessedEvents processed;

	private final VisitRecords records;

	private final LateCancellations lateCancellations;

	private final VisitEarnings visitEarnings;

	VisitListeners(ProcessedEvents processed, VisitRecords records, LateCancellations lateCancellations,
			VisitEarnings visitEarnings) {
		this.processed = processed;
		this.records = records;
		this.lateCancellations = lateCancellations;
		this.visitEarnings = visitEarnings;
	}

	@ApplicationModuleListener
	void on(OccurrenceStatusChanged event) {
		if (event.to() == OccurrenceStatus.NO_ACCESS) {
			// Staff confirmed the lead's no-access report (fulfilment's own transition): the providers'
			// shares, after that decision committed; no fee (D7; LateCancellations).
			this.processed.processOnce(NO_ACCESS_CHARGE_CONSUMER, event,
					() -> this.lateCancellations.recordNoAccess(event.occurrenceId()));
			return;
		}
		if (event.to() == OccurrenceStatus.COMPLETED) {
			// The providers' earnings, after the completion committed (VisitEarnings).
			this.processed.processOnce(VISIT_EARNINGS_CONSUMER, event,
					() -> this.visitEarnings.record(event.occurrenceId()));
			return;
		}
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

	/**
	 * An applied skip or reschedule: its fee invoice and the provider's share ({@link LateCancellations}).
	 * Every other change request is ignored before anything is read.
	 */
	@ApplicationModuleListener
	void on(ChangeRequestStatusChanged event) {
		if (event.to() != ChangeRequestStatus.APPLIED
				|| (event.kind() != ChangeRequestKind.SKIP && event.kind() != ChangeRequestKind.RESCHEDULE)) {
			return;
		}
		this.processed.processOnce(LATE_CANCELLATION_CONSUMER, event,
				() -> this.lateCancellations.record(event.changeRequestId()));
	}

}

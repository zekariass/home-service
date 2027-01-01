package com.homeservice.api.assignment;

import java.util.List;
import java.util.Set;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementStatusChanged;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatusChanged;
import com.homeservice.api.scheduling.agreement.OccurrencesGenerated;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Assignment's reactions to the scheduling module's events (assignment.yaml OCCURRENCE CHANGES;
 * Q18). Each runs in the event's market, entered before its own transaction, and is recorded with
 * {@link ProcessedEvents}; the work decides on the records as they are now
 * ({@link AssignmentReactions}).
 * <ul>
 * <li>{@link OccurrenceStatusChanged} to SKIPPED, RESCHEDULED or CANCELLED, and
 * {@link OccurrencesGenerated#cancelled()} (which also has one): the occurrence's work ends.</li>
 * <li>{@link OccurrenceStatusChanged} from EN_ROUTE to PROVIDER_CONFIRMED: the occurrence has not
 * begun again, so its ACCEPTED providers are re-checked (an offboarded one is released).</li>
 * <li>{@link OccurrencesGenerated#retimed()}: pending work held for the old times is cancelled.</li>
 * <li>{@link AgreementStatusChanged} to CANCELLED or COMPLETED: pending work of the agreement is
 * cancelled; ACCEPTED work stays, and its slot shows AGREEMENT_ENDED.</li>
 * </ul>
 * The occurrence's staffing record is its default until something changes it (RECORDS), so
 * {@link OccurrencesGenerated#created()} and a reschedule's new occurrence need nothing here yet;
 * their escalation timers come with the queue, and so do the escalations these changes
 * cause, the conversion of booking holds when an agreement becomes ACTIVE, and the extension of
 * commitments by an applied EXTENSION change request.
 */
@Component
class SchedulingListeners {

	static final String OCCURRENCE_CONSUMER = "assignment.occurrence-status";

	static final String GENERATED_CONSUMER = "assignment.occurrences-generated";

	static final String AGREEMENT_CONSUMER = "assignment.agreement-status";

	private static final Set<OccurrenceStatus> ENDED = Set.of(OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED,
			OccurrenceStatus.CANCELLED);

	private final ProcessedEvents processed;

	private final AssignmentReactions reactions;

	SchedulingListeners(ProcessedEvents processed, AssignmentReactions reactions) {
		this.processed = processed;
		this.reactions = reactions;
	}

	@ApplicationModuleListener
	void on(OccurrenceStatusChanged event) {
		if (event.from() == OccurrenceStatus.EN_ROUTE && event.to() == OccurrenceStatus.PROVIDER_CONFIRMED) {
			this.processed.processOnce(OCCURRENCE_CONSUMER, event,
					() -> this.reactions.occurrenceNotBegun(event.occurrenceId()));
			return;
		}
		if (!ENDED.contains(event.to())) {
			return;
		}
		this.processed.processOnce(OCCURRENCE_CONSUMER, event,
				() -> this.reactions.occurrencesChanged(List.of(event.occurrenceId()), List.of()));
	}

	@ApplicationModuleListener
	void on(OccurrencesGenerated event) {
		if (event.retimed().isEmpty() && event.cancelled().isEmpty()) {
			return;
		}
		this.processed.processOnce(GENERATED_CONSUMER, event,
				() -> this.reactions.occurrencesChanged(event.cancelled(), event.retimed()));
	}

	@ApplicationModuleListener
	void on(AgreementStatusChanged event) {
		if (event.to() != AgreementStatus.CANCELLED && event.to() != AgreementStatus.COMPLETED) {
			return;
		}
		this.processed.processOnce(AGREEMENT_CONSUMER, event, () -> this.reactions.agreementEnded(event.agreementId()));
	}

}

package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The scheduling rows of the occurrence transition table (Design §8.5).
 * <pre>
 * | From                          | Event      | Guard | To          | Side effects | Actors        |
 * | SCHEDULED, PROVIDER_CONFIRMED | SKIP       |       | SKIPPED     |              | STAFF, SYSTEM |
 * | SCHEDULED, PROVIDER_CONFIRMED | RESCHEDULE |       | RESCHEDULED |              | STAFF, SYSTEM |
 * | SCHEDULED, PROVIDER_CONFIRMED | CANCEL     |       | CANCELLED   |              | STAFF, SYSTEM |
 * </pre>
 * Every event comes from an applied change request (decided by operations, or by the system once
 * automatic approval exists), a plan change or a cancelled agreement, so the actor is staff or
 * the system. Provider assignment (P1.C1: scheduled to provider confirmed) and fulfilment (P1.E1:
 * en route, arrived, in progress, completed, missed, no access) add their rows to this table.
 */
final class OccurrenceLifecycle {

	/** The guards read nothing yet; the visit-day rows will. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<OccurrenceStatus, OccurrenceEvent, Context> TABLE = TransitionTable
		.builder("scheduling.occurrence", OccurrenceStatus.class, OccurrenceEvent.class, Context.class)
		.transition(OccurrenceStatus.SCHEDULED, OccurrenceEvent.SKIP, OccurrenceStatus.SKIPPED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.SKIP, OccurrenceStatus.SKIPPED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.SCHEDULED, OccurrenceEvent.RESCHEDULE, OccurrenceStatus.RESCHEDULED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.RESCHEDULE, OccurrenceStatus.RESCHEDULED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.SCHEDULED, OccurrenceEvent.CANCEL, OccurrenceStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.CANCEL, OccurrenceStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.build();

	private OccurrenceLifecycle() {
	}

	/** Whether the table can apply the event to an occurrence in this status. */
	static boolean allows(OccurrenceStatus status, OccurrenceEvent event) {
		return TABLE.find(status, event).isPresent();
	}

}

package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.shared.statemachine.ActorType.PROVIDER;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The scheduling rows of the occurrence transition table (Design §8.5).
 * <pre>
 * | From                          | Event      | Guard | To          | Side effects | Actors        |
 * | SCHEDULED, PROVIDER_CONFIRMED | SKIP       |       | SKIPPED     |              | STAFF, SYSTEM |
 * | SKIPPED                       | RESTORE    | held-unpaid | SCHEDULED |            | SYSTEM        |
 * | SCHEDULED, PROVIDER_CONFIRMED | RESCHEDULE |       | RESCHEDULED |              | STAFF, SYSTEM |
 * | SCHEDULED, PROVIDER_CONFIRMED | CANCEL     |       | CANCELLED   |              | STAFF, SYSTEM |
 * </pre>
 * Every event comes from an applied change request (decided by operations, or by the system once
 * automatic approval exists), a plan change or a cancelled agreement, so the actor is staff or
 * the system. Only the system restores a skipped visit: when a recurring plan's unpaid hold is
 * released, the visits the hold skipped that start after the lock window come back
 * ({@link AgreementService#setUnpaidHold}); a visit skipped for any other reason never does.
 * <p>
 * The lead rows (assignment.yaml STATUS DOMAINS; Plan P1.C1), which only the assignment module
 * applies, through {@link OccurrenceLeads}, from its ACCEPTED lead:
 * <pre>
 * | From                         | Event            | To                 | Actors                  |
 * | SCHEDULED                    | CONFIRM_PROVIDER | PROVIDER_CONFIRMED | PROVIDER, STAFF, SYSTEM |
 * | PROVIDER_CONFIRMED, EN_ROUTE | RELEASE_LEAD     | SCHEDULED          | STAFF, PROVIDER, SYSTEM |
 * | PROVIDER_CONFIRMED, EN_ROUTE | REPLACE_LEAD     | PROVIDER_CONFIRMED | PROVIDER, STAFF, SYSTEM |
 * </pre>
 * <p>
 * The visit-day rows (fulfilment.yaml, VISIT-DAY TRANSITIONS; Plan P1.E1a), which only the
 * fulfilment module applies, through {@link OccurrenceVisitDay}; their guards re-test the facts
 * fulfilment passes ({@link VisitDayFacts}):
 * <pre>
 * | From                          | Event           | Guard                       | To                 | Actors          |
 * | PROVIDER_CONFIRMED            | DEPART          | en-route-window-open        | EN_ROUTE           | PROVIDER, STAFF |
 * | EN_ROUTE                      | UNDO_DEPART     |                             | PROVIDER_CONFIRMED | STAFF           |
 * | PROVIDER_CONFIRMED, EN_ROUTE  | CHECK_IN        | check-in-accepted-in-window | ARRIVED            | PROVIDER, STAFF |
 * | ARRIVED                       | START           |                             | IN_PROGRESS        | PROVIDER, STAFF |
 * | IN_PROGRESS                   | COMPLETE        | completion-evidence-accepted| COMPLETED          | PROVIDER, STAFF |
 * | PROVIDER_CONFIRMED, EN_ROUTE  | MARK_MISSED     | missed-window-open          | MISSED             | STAFF           |
 * | ARRIVED, IN_PROGRESS          | REJECT_CHECK_IN |                             | MISSED             | STAFF           |
 * | PROVIDER_CONFIRMED, EN_ROUTE  | CONFIRM_NO_ACCESS | no-access-report-pending  | NO_ACCESS          | STAFF           |
 * </pre>
 * OPEN-QUESTION (P1.E0-C, Q2; https://github.com/zekariass/home-service/pull/46): these rows are the
 * contract's proposals (a check-in straight from PROVIDER_CONFIRMED, MISSED only by staff, a rejected
 * GPS check-in turning a visit under way into MISSED), for the owner to confirm. The rows from
 * EN_ROUTE for skip, reschedule and cancel are scheduling's follow-up; until then staff undo a
 * departure first.
 */
final class OccurrenceLifecycle {

	/**
	 * What the guards read: the facts fulfilment passes to the visit-day rows, and whether the
	 * visit is held for an unpaid cycle (the restore row); {@link #NONE} for every other row.
	 */
	record Context(VisitDayFacts facts, boolean heldUnpaid) {

		static final Context NONE = new Context(VisitDayFacts.NONE, false);

		/** The visit-day rows' context. */
		static Context visitDay(VisitDayFacts facts) {
			return new Context(facts, false);
		}

		/** The restore row's context, from the visit's own hold mark. */
		static Context restoring(OccurrenceEntity occurrence) {
			return new Context(VisitDayFacts.NONE, occurrence.isHeldUnpaid());
		}

	}

	/** Only a visit the unpaid hold skipped comes back, never one skipped for another reason. */
	static final Guard<Context> HELD_UNPAID = Guard.of("held-unpaid", Context::heldUnpaid);

	static final Guard<Context> EN_ROUTE_WINDOW_OPEN = Guard.of("en-route-window-open",
			context -> context.facts().windowOpen());

	static final Guard<Context> CHECK_IN_ACCEPTED_IN_WINDOW = Guard.of("check-in-accepted-in-window",
			context -> context.facts().windowOpen() && context.facts().evidenceAccepted());

	static final Guard<Context> COMPLETION_EVIDENCE_ACCEPTED = Guard.of("completion-evidence-accepted",
			context -> context.facts().evidenceAccepted());

	static final Guard<Context> MISSED_WINDOW_OPEN = Guard.of("missed-window-open",
			context -> context.facts().windowOpen());

	/** Fulfilment holds the lead's PENDING no-access report (P1.E1b; fulfilment's fact). */
	static final Guard<Context> NO_ACCESS_REPORT_PENDING = Guard.of("no-access-report-pending",
			context -> context.facts().noAccessReportPending());

	static final TransitionTable<OccurrenceStatus, OccurrenceEvent, Context> TABLE = TransitionTable
		.builder("scheduling.occurrence", OccurrenceStatus.class, OccurrenceEvent.class, Context.class)
		.transition(OccurrenceStatus.SCHEDULED, OccurrenceEvent.SKIP, OccurrenceStatus.SKIPPED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.SKIP, OccurrenceStatus.SKIPPED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.SKIPPED, OccurrenceEvent.RESTORE, OccurrenceStatus.SCHEDULED)
		.allowedActors(SYSTEM)
		.guard(HELD_UNPAID)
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
		// Visit day (fulfilment, through OccurrenceVisitDay).
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.DEPART, OccurrenceStatus.EN_ROUTE)
		.allowedActors(PROVIDER, STAFF)
		.guard(EN_ROUTE_WINDOW_OPEN)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.UNDO_DEPART, OccurrenceStatus.PROVIDER_CONFIRMED)
		.allowedActors(STAFF)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.CHECK_IN, OccurrenceStatus.ARRIVED)
		.allowedActors(PROVIDER, STAFF)
		.guard(CHECK_IN_ACCEPTED_IN_WINDOW)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.CHECK_IN, OccurrenceStatus.ARRIVED)
		.allowedActors(PROVIDER, STAFF)
		.guard(CHECK_IN_ACCEPTED_IN_WINDOW)
		.add()
		.transition(OccurrenceStatus.ARRIVED, OccurrenceEvent.START, OccurrenceStatus.IN_PROGRESS)
		.allowedActors(PROVIDER, STAFF)
		.add()
		.transition(OccurrenceStatus.IN_PROGRESS, OccurrenceEvent.COMPLETE, OccurrenceStatus.COMPLETED)
		.allowedActors(PROVIDER, STAFF)
		.guard(COMPLETION_EVIDENCE_ACCEPTED)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.MARK_MISSED, OccurrenceStatus.MISSED)
		.allowedActors(STAFF)
		.guard(MISSED_WINDOW_OPEN)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.MARK_MISSED, OccurrenceStatus.MISSED)
		.allowedActors(STAFF)
		.guard(MISSED_WINDOW_OPEN)
		.add()
		.transition(OccurrenceStatus.ARRIVED, OccurrenceEvent.REJECT_CHECK_IN, OccurrenceStatus.MISSED)
		.allowedActors(STAFF)
		.add()
		.transition(OccurrenceStatus.IN_PROGRESS, OccurrenceEvent.REJECT_CHECK_IN, OccurrenceStatus.MISSED)
		.allowedActors(STAFF)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.CONFIRM_NO_ACCESS, OccurrenceStatus.NO_ACCESS)
		.allowedActors(STAFF)
		.guard(NO_ACCESS_REPORT_PENDING)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.CONFIRM_NO_ACCESS, OccurrenceStatus.NO_ACCESS)
		.allowedActors(STAFF)
		.guard(NO_ACCESS_REPORT_PENDING)
		.add()
		// The lead (assignment, through OccurrenceLeads).
		.transition(OccurrenceStatus.SCHEDULED, OccurrenceEvent.CONFIRM_PROVIDER, OccurrenceStatus.PROVIDER_CONFIRMED)
		.allowedActors(PROVIDER, STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.RELEASE_LEAD, OccurrenceStatus.SCHEDULED)
		.allowedActors(STAFF, PROVIDER, SYSTEM)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.RELEASE_LEAD, OccurrenceStatus.SCHEDULED)
		.allowedActors(STAFF, PROVIDER, SYSTEM)
		.add()
		.transition(OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceEvent.REPLACE_LEAD,
				OccurrenceStatus.PROVIDER_CONFIRMED)
		.allowedActors(PROVIDER, STAFF, SYSTEM)
		.add()
		.transition(OccurrenceStatus.EN_ROUTE, OccurrenceEvent.REPLACE_LEAD, OccurrenceStatus.PROVIDER_CONFIRMED)
		.allowedActors(PROVIDER, STAFF, SYSTEM)
		.add()
		.build();

	private OccurrenceLifecycle() {
	}

	/** Whether the table can apply the event to an occurrence in this status. */
	static boolean allows(OccurrenceStatus status, OccurrenceEvent event) {
		return TABLE.find(status, event).isPresent();
	}

}

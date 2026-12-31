package com.homeservice.api.fulfilment;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The no-access report transition table (fulfilment.yaml, "No-access report decision"; Design §8.5).
 * A report is created PENDING by the lead, its first history entry; then:
 * <pre>
 * | From    | Event    | To        | Actors |
 * | PENDING | CONFIRM  | CONFIRMED | STAFF  |
 * | PENDING | REJECT   | REJECTED  | STAFF  |
 * | PENDING | WITHDRAW | WITHDRAWN | SYSTEM |
 * </pre>
 * WITHDRAW is the system's when the lead checks in after all, is released or replaced, or the
 * occurrence is skipped, rescheduled or cancelled.
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q2 and Q8; https://github.com/zekariass/home-service/pull/46): proposed, for
 * the owner to confirm, including that staff confirm the report before the occurrence is NO_ACCESS.
 */
final class NoAccessReportLifecycle {

	enum Event {

		CONFIRM, REJECT, WITHDRAW

	}

	/** The guards read nothing. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<NoAccessReportStatus, Event, Context> TABLE = TransitionTable
		.builder("fulfilment.no-access-report", NoAccessReportStatus.class, Event.class, Context.class)
		.transition(NoAccessReportStatus.PENDING, Event.CONFIRM, NoAccessReportStatus.CONFIRMED)
		.allowedActors(STAFF)
		.add()
		.transition(NoAccessReportStatus.PENDING, Event.REJECT, NoAccessReportStatus.REJECTED)
		.allowedActors(STAFF)
		.add()
		.transition(NoAccessReportStatus.PENDING, Event.WITHDRAW, NoAccessReportStatus.WITHDRAWN)
		.allowedActors(SYSTEM)
		.add()
		.build();

	private NoAccessReportLifecycle() {
	}

}

package com.homeservice.api.fulfilment;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The check-in verification transition table (fulfilment.yaml, "Check-in verification"; Design §6.5).
 * A check-in is created VERIFIED (by code or QR, or recorded by operations) or PENDING_VERIFICATION
 * (by GPS), its first history entry; then:
 * <pre>
 * | From                 | Event  | To       | Actors |
 * | PENDING_VERIFICATION | VERIFY | VERIFIED | STAFF  |
 * | PENDING_VERIFICATION | REJECT | REJECTED | STAFF  |
 * </pre>
 * OPEN-QUESTION (P1.E0-C, Q2; https://github.com/zekariass/home-service/pull/46): proposed, for the
 * owner to confirm.
 */
final class CheckInVerificationLifecycle {

	enum Event {

		VERIFY, REJECT

	}

	/** The guards read nothing. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<CheckInVerification, Event, Context> TABLE = TransitionTable
		.builder("fulfilment.check-in-verification", CheckInVerification.class, Event.class, Context.class)
		.transition(CheckInVerification.PENDING_VERIFICATION, Event.VERIFY, CheckInVerification.VERIFIED)
		.allowedActors(STAFF)
		.add()
		.transition(CheckInVerification.PENDING_VERIFICATION, Event.REJECT, CheckInVerification.REJECTED)
		.allowedActors(STAFF)
		.add()
		.build();

	private CheckInVerificationLifecycle() {
	}

}

package com.homeservice.api.fulfilment;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The rating visibility transition table (fulfilment.yaml, RATINGS AND FEEDBACK, moderateAdminRating;
 * Design §12.1). A rating is created VISIBLE by the recipient customer, its first history entry; then:
 * <pre>
 * | From    | Event   | To      | Actors |
 * | VISIBLE | HIDE    | HIDDEN  | STAFF  |
 * | HIDDEN  | RESTORE | VISIBLE | STAFF  |
 * </pre>
 * Staff need {@code fulfilment.moderate-ratings} and {@code fulfilment.view-ratings}; the rating
 * itself is never changed or deleted.
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q13; https://github.com/zekariass/home-service/pull/46): moderation reasons
 * and whether the customer is told are not settled; this table is the contract's placeholder.
 */
final class RatingLifecycle {

	enum Event {

		HIDE, RESTORE

	}

	/** The guards read nothing. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<RatingVisibility, Event, Context> TABLE = TransitionTable
		.builder("fulfilment.rating", RatingVisibility.class, Event.class, Context.class)
		.transition(RatingVisibility.VISIBLE, Event.HIDE, RatingVisibility.HIDDEN)
		.allowedActors(STAFF)
		.add()
		.transition(RatingVisibility.HIDDEN, Event.RESTORE, RatingVisibility.VISIBLE)
		.allowedActors(STAFF)
		.add()
		.build();

	private RatingLifecycle() {
	}

}

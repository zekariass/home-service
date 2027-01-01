package com.homeservice.api.support;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The first-visit review status domain (support.yaml, "Status domains"; Design §12.4). The system
 * creates a review PENDING when a provider's assignment to one of their first visits of an
 * enhanced-tier service with a household becomes ACCEPTED, and cancels it when the visit does not
 * happen with them. A supervisor records the finding; the safeguarding officer approves it, returns
 * it to be done again, or escalates it, never the staff member who recorded the finding and never the
 * one who performed it. APPROVED, ESCALATED and CANCELLED are final.
 * <p>
 * A CONCERNS finding waiting for the officer holds the provider back from new enhanced-tier work
 * until the officer decides (Q8, owner 2026-12-31: "also hide the provider from new enhanced-tier
 * work until the officer has acted"); any decision is the officer acting.
 */
public final class FirstVisitReviewLifecycle {

	/** The record type of first-visit reviews in the status history and the access log. */
	public static final String RECORD_TYPE = "support.first-visit-review";

	/** The event of a review's first history entry. */
	public static final String CREATED_EVENT = "CREATE";

	public enum Event {

		RECORD_NO_CONCERNS, RECORD_CONCERNS, CANCEL, APPROVE, RETURN, ESCALATE

	}

	/**
	 * @param deciderApart the staff member deciding neither recorded the latest finding nor performed
	 * it
	 */
	public record Context(boolean deciderApart) {

	}

	/** The officer who decides is never the recorder and never the one who performed the finding. */
	public static final Guard<Context> DECIDER_APART = Guard.of("decider-not-recorder-or-performer",
			Context::deciderApart);

	/** Q8: the provider is held back from new enhanced-tier work until the officer decides. */
	public static final SideEffect HELD_FROM_NEW_WORK = SideEffect.named("provider-held-from-new-enhanced-work");

	/** Q8: the officer decided, so the hold of a CONCERNS finding ends. */
	public static final SideEffect HOLD_ENDS = SideEffect.named("provider-hold-ends");

	public static final TransitionTable<FirstVisitReviewStatus, Event, Context> TABLE = TransitionTable
		.builder("support-first-visit-review", FirstVisitReviewStatus.class, Event.class, Context.class)
		.transition(FirstVisitReviewStatus.PENDING, Event.RECORD_NO_CONCERNS, FirstVisitReviewStatus.AWAITING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(FirstVisitReviewStatus.PENDING, Event.RECORD_CONCERNS, FirstVisitReviewStatus.AWAITING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.sideEffects(HELD_FROM_NEW_WORK)
		.add()
		.transition(FirstVisitReviewStatus.PENDING, Event.CANCEL, FirstVisitReviewStatus.CANCELLED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.APPROVE, FirstVisitReviewStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.sideEffects(HOLD_ENDS)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.RETURN, FirstVisitReviewStatus.PENDING)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.sideEffects(HOLD_ENDS)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.ESCALATE, FirstVisitReviewStatus.ESCALATED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.sideEffects(HOLD_ENDS)
		.add()
		.build();

	private FirstVisitReviewLifecycle() {
	}

}

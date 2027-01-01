package com.homeservice.api.support;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The first-visit review status domain (support.yaml, "Status domains"; Design §12.4). The system
 * creates a review PENDING when a provider's assignment to one of their first visits of an
 * enhanced-tier service with a household becomes ACCEPTED, and cancels it when the visit does not
 * happen with them. A supervisor records the finding; the safeguarding officer approves it, returns
 * it to be done again, or escalates it, never the staff member who recorded the finding and never the
 * one who performed it. The officer may approve an ESCALATED review later. APPROVED and CANCELLED
 * are final.
 * <p>
 * Q8 (owner 2026-12-31: "also hide the provider from new enhanced-tier work until the officer has
 * acted"): a review whose latest finding is CONCERNS holds the provider back from new enhanced-tier
 * work while it is AWAITING_APPROVAL, PENDING (returned to be done again) or ESCALATED
 * ({@code SafeguardingClearances#heldFromNewWork}, read from the stored status and result). It ends
 * only when the officer APPROVES it, or when the finding done again after a RETURN is NO_CONCERNS.
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/131): what the officer's APPROVE of a
 * CONCERNS finding means (the concern is resolved, or accepted) is not settled; placeholder: it ends
 * the hold, as the officer having acted.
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

	public static final TransitionTable<FirstVisitReviewStatus, Event, Context> TABLE = TransitionTable
		.builder("support-first-visit-review", FirstVisitReviewStatus.class, Event.class, Context.class)
		.transition(FirstVisitReviewStatus.PENDING, Event.RECORD_NO_CONCERNS, FirstVisitReviewStatus.AWAITING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(FirstVisitReviewStatus.PENDING, Event.RECORD_CONCERNS, FirstVisitReviewStatus.AWAITING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(FirstVisitReviewStatus.PENDING, Event.CANCEL, FirstVisitReviewStatus.CANCELLED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.APPROVE, FirstVisitReviewStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.RETURN, FirstVisitReviewStatus.PENDING)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.add()
		.transition(FirstVisitReviewStatus.AWAITING_APPROVAL, Event.ESCALATE, FirstVisitReviewStatus.ESCALATED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.add()
		// The officer lifts the Q8 hold of an escalated review (orchestrator, 2027-01-01).
		.transition(FirstVisitReviewStatus.ESCALATED, Event.APPROVE, FirstVisitReviewStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.add()
		.build();

	private FirstVisitReviewLifecycle() {
	}

}

package com.homeservice.api.promotions;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The promotion status domain (promotions.yaml, STATE MACHINES; this contract's placeholders, since
 * Design §8.5 lists none for promotions). Created DRAFT by staff; activated only by a checker who is
 * not a maker (MAKER-CHECKER, Q18). Pausing and ending take effect at once and release nothing: each
 * hold is re-checked when it would be committed. The service checks each guard first and answers
 * with the contract's status (403 for a maker, 422 for a passed validity, 409 for a second
 * referral programme), so the guards hold whenever the table is reached through it.
 */
public final class PromotionLifecycle {

	/** The record type of promotions in the status history. */
	public static final String RECORD_TYPE = "promotions.promotion";

	/** The event of a promotion's first history entry. */
	public static final String CREATED_EVENT = "CREATE";

	public enum Event {

		SUBMIT, WITHDRAW, APPROVE, REJECT, PAUSE, RESUME, END, EXPIRE

	}

	/**
	 * @param complete the terms are complete and valid for submission
	 * @param approverIsNotMaker the checker is not a maker of the promotion
	 * @param notExpired its {@code validUntil}, if set, is still ahead
	 * @param noOtherActiveReferral for a REFERRAL promotion, no other is ACTIVE in the market (always
	 * true for a CODE promotion)
	 */
	public record Context(boolean complete, boolean approverIsNotMaker, boolean notExpired,
			boolean noOtherActiveReferral) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true, true, true, true);

	}

	public static final Guard<Context> COMPLETE_AND_VALID = Guard.of("complete-and-valid", Context::complete);

	public static final Guard<Context> APPROVER_IS_NOT_MAKER = Guard.of("approver-is-not-maker",
			Context::approverIsNotMaker);

	public static final Guard<Context> NOT_EXPIRED = Guard.of("not-expired", Context::notExpired);

	/** Approving needs all three: approver-is-not-maker, not-expired, one-active-referral-programme. */
	public static final Guard<Context> APPROVABLE = Guard.of(
			"approver-is-not-maker-not-expired-one-active-referral-programme",
			context -> context.approverIsNotMaker() && context.notExpired() && context.noOtherActiveReferral());

	/** The expiry timer fired at or after {@code validUntil}. */
	public static final Guard<Context> VALIDITY_ENDED = Guard.of("validity-ended", context -> !context.notExpired());

	public static final TransitionTable<PromotionStatus, Event, Context> TABLE = TransitionTable
		.builder("promotions-promotion", PromotionStatus.class, Event.class, Context.class)
		.transition(PromotionStatus.DRAFT, Event.SUBMIT, PromotionStatus.PENDING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.guard(COMPLETE_AND_VALID)
		.add()
		.transition(PromotionStatus.PENDING_APPROVAL, Event.WITHDRAW, PromotionStatus.DRAFT)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(PromotionStatus.PENDING_APPROVAL, Event.APPROVE, PromotionStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.guard(APPROVABLE)
		.add()
		.transition(PromotionStatus.PENDING_APPROVAL, Event.REJECT, PromotionStatus.DRAFT)
		.allowedActors(ActorType.STAFF)
		.guard(APPROVER_IS_NOT_MAKER)
		.add()
		.transition(PromotionStatus.ACTIVE, Event.PAUSE, PromotionStatus.PAUSED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(PromotionStatus.PAUSED, Event.RESUME, PromotionStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.guard(NOT_EXPIRED)
		.add()
		.transition(PromotionStatus.DRAFT, Event.END, PromotionStatus.ENDED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(PromotionStatus.ACTIVE, Event.END, PromotionStatus.ENDED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(PromotionStatus.PAUSED, Event.END, PromotionStatus.ENDED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(PromotionStatus.ACTIVE, Event.EXPIRE, PromotionStatus.ENDED)
		.allowedActors(ActorType.SYSTEM)
		.guard(VALIDITY_ENDED)
		.add()
		.transition(PromotionStatus.PAUSED, Event.EXPIRE, PromotionStatus.ENDED)
		.allowedActors(ActorType.SYSTEM)
		.guard(VALIDITY_ENDED)
		.add()
		.build();

	private PromotionLifecycle() {
	}

}

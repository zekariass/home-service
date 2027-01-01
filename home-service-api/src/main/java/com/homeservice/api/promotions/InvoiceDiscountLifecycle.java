package com.homeservice.api.promotions;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The discount status domain (promotions.yaml, STATE MACHINES). Created HELD by the customer at
 * checkout; committed to APPLIED only by billing's attempt start (its credit note is the row's side
 * effect, issued in the same transaction); released by the customer, its hold timer, or promotions
 * when it is no longer valid. A SERVICE_CREDIT discount's "use" is the credit it reserves of the
 * payer's grants. APPLIED -restore-> RESTORED (Q12, decided with D13): when billing voids an
 * invoice before anything was paid on it, its applied discounts give back what they took, a code's
 * use and a credit discount's credit ({@link DiscountRestores}). A partial credit or refund of an
 * invoice restores nothing yet: that needs billing's per-line split of every credit note
 * (promotions.yaml, Follow-ups).
 */
public final class InvoiceDiscountLifecycle {

	/** The record type of discounts in the status history. */
	public static final String RECORD_TYPE = "promotions.invoice-discount";

	/** The event of a discount's first history entry. */
	public static final String HELD_EVENT = "HOLD";

	public enum Event {

		COMMIT, REMOVE, EXPIRE, INVALIDATE, RESTORE

	}

	/** @param holdTimeReached the server's clock is at or after the discount's {@code heldUntil} */
	public record Context(boolean holdTimeReached) {

	}

	public static final Guard<Context> HOLD_TIME_REACHED = Guard.of("hold-time-reached", Context::holdTimeReached);

	/** Billing issues the discount's credit note against the invoice, in the same transaction. */
	public static final SideEffect ISSUE_CREDIT_NOTE = SideEffect.named("issue-credit-note");

	/**
	 * The discount's use (or credit) is given back, in the same transaction: a held credit
	 * discount's reservations, or an applied one's spent credit as new RESTORED grants.
	 */
	public static final SideEffect GIVE_BACK_USE = SideEffect.named("give-back-use");

	public static final TransitionTable<InvoiceDiscountStatus, Event, Context> TABLE = TransitionTable
		.builder("promotions-invoice-discount", InvoiceDiscountStatus.class, Event.class, Context.class)
		.transition(InvoiceDiscountStatus.HELD, Event.COMMIT, InvoiceDiscountStatus.APPLIED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(ISSUE_CREDIT_NOTE)
		.add()
		.transition(InvoiceDiscountStatus.HELD, Event.REMOVE, InvoiceDiscountStatus.RELEASED)
		.allowedActors(ActorType.CUSTOMER)
		.sideEffects(GIVE_BACK_USE)
		.add()
		.transition(InvoiceDiscountStatus.HELD, Event.EXPIRE, InvoiceDiscountStatus.RELEASED)
		.allowedActors(ActorType.SYSTEM)
		.guard(HOLD_TIME_REACHED)
		.sideEffects(GIVE_BACK_USE)
		.add()
		.transition(InvoiceDiscountStatus.HELD, Event.INVALIDATE, InvoiceDiscountStatus.RELEASED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(GIVE_BACK_USE)
		.add()
		.transition(InvoiceDiscountStatus.APPLIED, Event.RESTORE, InvoiceDiscountStatus.RESTORED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(GIVE_BACK_USE)
		.add()
		.build();

	private InvoiceDiscountLifecycle() {
	}

}

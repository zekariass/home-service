package com.homeservice.api.ledger;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The earning state machine (Design §10.8, §8.5). Every row posts a ledger transaction
 * ({@link #POST_TO_LEDGER}) that moves the earning's money to the account of its new state, in
 * the same database transaction as the status change. The posting rule for each row is in
 * {@code PostingRules.earningTransition}.
 *
 * <pre>
 * | From      | Event         | Guard                | To        | Side effects                 | Allowed actors        |
 * |-----------|---------------|----------------------|-----------|------------------------------|-----------------------|
 * | PENDING   | RELEASE       | hold-period-elapsed- | AVAILABLE | post-to-ledger               | STAFF, SYSTEM         |
 * |           |               | and-not-held         |           |                              |                       |
 * | AVAILABLE | ADD_TO_PAYOUT | not-held             | IN_PAYOUT | post-to-ledger               | STAFF, SYSTEM         |
 * | IN_PAYOUT | PAYOUT_FAILED |                      | AVAILABLE | post-to-ledger               | STAFF, SYSTEM, GATEWAY|
 * | IN_PAYOUT | CONFIRM_PAID  |                      | PAID      | post-to-ledger               | STAFF, GATEWAY        |
 * | PENDING   | REVERSE       | reason-given         | REVERSED  | post-to-ledger, audit        | STAFF, SYSTEM         |
 * | AVAILABLE | REVERSE       | reason-given         | REVERSED  | post-to-ledger, audit        | STAFF, SYSTEM         |
 * </pre>
 *
 * A table row has one guard, so RELEASE's guard is both conditions: the hold period has elapsed
 * and nothing holds the earning (no hold, no reversal waiting for approval; ledger.yaml, HOLDS).
 * Customers and providers never move an earning. An earning in a payout must leave it
 * ({@code PAYOUT_FAILED}) before it can be reversed, and a paid earning is never reversed here:
 * recovering money already paid out is an open question (see {@code PostingRules}).
 */
public final class EarningTransitions {

	/** The record type of earnings in the status history. */
	public static final String RECORD_TYPE = "ledger.earning";

	/** The hold (dispute window) has ended: {@code now >= availableAt}. */
	public static final Guard<EarningContext> HOLD_PERIOD_ELAPSED = Guard.of("hold-period-elapsed",
			EarningContext::holdPeriodElapsed);

	/**
	 * Nothing stops the earning: no hold (staff or by another module's record) and no reversal
	 * waiting for approval (ledger.yaml, HOLDS).
	 */
	public static final Guard<EarningContext> NOT_HELD = Guard.of("not-held", EarningContext::notHeld);

	/** The release's guard: {@link #HOLD_PERIOD_ELAPSED} and {@link #NOT_HELD}. */
	public static final Guard<EarningContext> HOLD_PERIOD_ELAPSED_AND_NOT_HELD = Guard.of(
			"hold-period-elapsed-and-not-held", context -> context.holdPeriodElapsed() && context.notHeld());

	/** A reversal needs a reason, which is kept in the status history and on the transaction. */
	public static final Guard<EarningContext> REASON_GIVEN = Guard.of("reason-given", EarningContext::reasonGiven);

	/** Post the transition's ledger transaction. */
	public static final SideEffect POST_TO_LEDGER = SideEffect.named("post-to-ledger");

	/** Append the action to the audit log (a high-impact financial action, Design §15.5). */
	public static final SideEffect AUDIT = SideEffect.named("audit");

	public static final TransitionTable<EarningStatus, EarningEvent, EarningContext> TABLE = TransitionTable
		.builder(RECORD_TYPE, EarningStatus.class, EarningEvent.class, EarningContext.class)
		.transition(EarningStatus.PENDING, EarningEvent.RELEASE, EarningStatus.AVAILABLE)
		.allowedActors(STAFF, SYSTEM)
		.guard(HOLD_PERIOD_ELAPSED_AND_NOT_HELD)
		.sideEffects(POST_TO_LEDGER)
		.add()
		.transition(EarningStatus.AVAILABLE, EarningEvent.ADD_TO_PAYOUT, EarningStatus.IN_PAYOUT)
		.allowedActors(STAFF, SYSTEM)
		.guard(NOT_HELD)
		.sideEffects(POST_TO_LEDGER)
		.add()
		.transition(EarningStatus.IN_PAYOUT, EarningEvent.PAYOUT_FAILED, EarningStatus.AVAILABLE)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.sideEffects(POST_TO_LEDGER)
		.add()
		.transition(EarningStatus.IN_PAYOUT, EarningEvent.CONFIRM_PAID, EarningStatus.PAID)
		.allowedActors(STAFF, GATEWAY)
		.sideEffects(POST_TO_LEDGER)
		.add()
		.transition(EarningStatus.PENDING, EarningEvent.REVERSE, EarningStatus.REVERSED)
		.allowedActors(STAFF, SYSTEM)
		.guard(REASON_GIVEN)
		.sideEffects(POST_TO_LEDGER, AUDIT)
		.add()
		.transition(EarningStatus.AVAILABLE, EarningEvent.REVERSE, EarningStatus.REVERSED)
		.allowedActors(STAFF, SYSTEM)
		.guard(REASON_GIVEN)
		.sideEffects(POST_TO_LEDGER, AUDIT)
		.add()
		.build();

	private EarningTransitions() {
	}

}

package com.homeservice.api.ledger;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payout item state machine (ledger.yaml, PAYOUT ITEM STATES; Design §8.5), with the earning
 * transitions each row applies to every earning in the item (EarningTransitions; P1.F2 adds no
 * earning row):
 *
 * <pre>
 * | From    | Event        | Guard             | To        | Allowed actors | Earnings                     |
 * |---------|--------------|-------------------|-----------|----------------|------------------------------|
 * | PENDING | SEND         |                   | SENT      | STAFF, SYSTEM  | stay IN_PAYOUT               |
 * | PENDING | CANCEL       |                   | CANCELLED | STAFF          | -payout-failed-> AVAILABLE   |
 * | SENT    | CONFIRM_PAID |                   | PAID      | STAFF, GATEWAY | -confirm-paid-> PAID; tips   |
 * |         |              |                   |           |                | paid out                     |
 * | SENT    | FAIL         | failure-code-given| FAILED    | STAFF, GATEWAY | -payout-failed-> AVAILABLE;  |
 * |         |              |                   |           |                | tips owed again              |
 * </pre>
 *
 * STAFF sends by exporting the bank file and applies the bank's result; SYSTEM and GATEWAY are the
 * transfer channel's (P1.F2-2).
 */
public final class PayoutItemTransitions {

	/** The record type of payout items in the status history. */
	public static final String RECORD_TYPE = "ledger.payout-item";

	/** A failed item says why, as a PayoutFailureCode. */
	public static final Guard<Context> FAILURE_CODE_GIVEN = Guard.of("failure-code-given",
			context -> context.failureCode() != null);

	public static final TransitionTable<PayoutItemStatus, PayoutItemEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, PayoutItemStatus.class, PayoutItemEvent.class, Context.class)
		.transition(PayoutItemStatus.PENDING, PayoutItemEvent.SEND, PayoutItemStatus.SENT)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(PayoutItemStatus.PENDING, PayoutItemEvent.CANCEL, PayoutItemStatus.CANCELLED)
		.allowedActors(STAFF)
		.add()
		.transition(PayoutItemStatus.SENT, PayoutItemEvent.CONFIRM_PAID, PayoutItemStatus.PAID)
		.allowedActors(STAFF, GATEWAY)
		.add()
		.transition(PayoutItemStatus.SENT, PayoutItemEvent.FAIL, PayoutItemStatus.FAILED)
		.allowedActors(STAFF, GATEWAY)
		.guard(FAILURE_CODE_GIVEN)
		.add()
		.build();

	/**
	 * What the guards read.
	 * @param failureCode why the item failed, for FAIL
	 */
	public record Context(@Nullable PayoutFailureCode failureCode) {

	}

	private PayoutItemTransitions() {
	}

}

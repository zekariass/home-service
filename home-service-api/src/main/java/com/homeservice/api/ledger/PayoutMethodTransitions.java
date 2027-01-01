package com.homeservice.api.ledger;

import static com.homeservice.api.shared.statemachine.ActorType.PROVIDER;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payout method state machine (ledger.yaml, PAYOUT METHOD STATES). A method is created ACTIVE
 * when the provider adds it (recorded with {@code StatusChange.created}, event {@code ADD}, after a
 * fresh step-up); adding another one replaces it in the same transaction.
 *
 * <pre>
 * | From   | Event   | Guard | To       | Allowed actors |
 * |--------|---------|-------|----------|----------------|
 * | ACTIVE | REPLACE |       | REPLACED | PROVIDER       |
 * </pre>
 */
public final class PayoutMethodTransitions {

	/** The record type of payout methods in the status history. */
	public static final String RECORD_TYPE = "ledger.payout-method";

	/** The event that creates a method, in its first StatusHistory entry. */
	public static final String ADD = "ADD";

	public static final TransitionTable<PayoutMethodStatus, PayoutMethodEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, PayoutMethodStatus.class, PayoutMethodEvent.class, Context.class)
		.transition(PayoutMethodStatus.ACTIVE, PayoutMethodEvent.REPLACE, PayoutMethodStatus.REPLACED)
		.allowedActors(PROVIDER)
		.add()
		.build();

	/** The table's guards read nothing. */
	public record Context() {

	}

	private PayoutMethodTransitions() {
	}

}

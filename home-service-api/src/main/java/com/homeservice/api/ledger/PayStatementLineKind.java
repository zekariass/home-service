package com.homeservice.api.ledger;

/** What a pay statement line is (ledger.yaml PayStatementLine). */
public enum PayStatementLineKind {

	/** An earning recorded, with its breakdown; the amount is its net. */
	EARNING,

	/** An earning reversed, possibly of an earlier period; the amount is minus its net. */
	EARNING_REVERSED,

	/** A tip share received. */
	TIP,

	/**
	 * A tip share refunded before payout, a negative amount. Not listed yet: the ledger has no
	 * posting rule for a tip refund (Follow-ups).
	 */
	TIP_REFUNDED,

	/**
	 * A payout item confirmed PAID, in the period it was confirmed in; the amount paid, positive.
	 * Not part of the statement's net: a payout pays what was earned before (ledger.yaml PAY
	 * STATEMENT).
	 */
	PAYOUT

}

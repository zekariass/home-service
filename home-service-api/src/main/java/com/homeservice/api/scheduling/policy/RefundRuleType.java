package com.homeservice.api.scheduling.policy;

/** The refund rule types of a {@link PolicyKind#REFUND} policy. */
public enum RefundRuleType {

	/** Everything paid is refunded. */
	FULL,

	/** Nothing is refunded. */
	NONE,

	/** A percentage of what was paid, rounded with the policy's rounding. */
	PERCENTAGE_OF_PAID,

	/**
	 * What was paid less the charge that applied (from the cancellation or rescheduling policy),
	 * never less than zero. A charge larger than what was paid is billing's concern.
	 */
	PAID_MINUS_CHARGE,

	/**
	 * The uncovered share of the period: paid × uncovered units ÷ period units, rounded with the
	 * policy's rounding. Needs a {@link RefundBasis.CoverGap}.
	 */
	PRO_RATA

}

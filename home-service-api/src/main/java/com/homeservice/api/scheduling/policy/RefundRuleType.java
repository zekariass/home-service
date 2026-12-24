package com.homeservice.api.scheduling.policy;

/**
 * The refund rule types of a {@link PolicyKind#REFUND} policy. Which ones each case allows is
 * {@link RefundCase#allowedRules()}. A refund is always from zero to what was paid.
 */
public enum RefundRuleType {

	/** Everything paid is refunded. */
	FULL,

	/** Nothing is refunded. */
	NONE,

	/**
	 * A percentage of what was paid, rounded with the policy's rounding, never more than was paid.
	 */
	PERCENTAGE_OF_PAID,

	/**
	 * What was paid less the charge that applied (from the cancellation or rescheduling policy),
	 * never less than zero. A charge larger than what was paid is billing's concern.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O4): which amount the
	 * charge's percentage was taken from (list price, discounted price, or what was paid after
	 * promotions and credits, Design §6.8, §10.9) decides whether a discounted customer can lose
	 * everything they paid. It is tied to P0.23's price snapshot and not decided here.
	 */
	PAID_MINUS_CHARGE,

	/**
	 * The uncovered share of the period: paid × uncovered units ÷ period units, rounded with the
	 * policy's rounding, never more than was paid. Needs a {@link RefundBasis.CoverGap}.
	 */
	PRO_RATA

}

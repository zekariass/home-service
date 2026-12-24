package com.homeservice.api.ledger;

/**
 * The events that move an earning between {@link EarningStatus states}; see
 * {@link EarningTransitions#TABLE} for which applies where and who may apply it.
 */
public enum EarningEvent {

	/** The hold is over: the earning becomes available for payout. */
	RELEASE,

	/** The earning is put into a payout. */
	ADD_TO_PAYOUT,

	/** The payout failed or the earning was taken out of it: it is available again. */
	PAYOUT_FAILED,

	/** The payout is confirmed: the provider has been paid. */
	CONFIRM_PAID,

	/** The earning is cancelled before payout, with a reason. */
	REVERSE

}

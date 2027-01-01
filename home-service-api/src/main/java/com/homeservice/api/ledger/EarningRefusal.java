package com.homeservice.api.ledger;

/**
 * Why {@link EarningsService#recordEarning} would refuse an earning ({@link EarningsService#refusalOf}).
 */
public enum EarningRefusal {

	/** The gross pay or a pay line has more decimal places than its currency allows. */
	AMOUNT_NOT_ALIGNED,

	/** The net pay after the market's withholding is not positive. */
	NET_NOT_POSITIVE,

	/** The source key was recorded with another provider, reference, pay rule, amount or time. */
	IDEMPOTENCY_CONFLICT

}

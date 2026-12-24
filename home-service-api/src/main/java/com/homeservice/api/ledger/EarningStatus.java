package com.homeservice.api.ledger;

/**
 * The states of a provider's earning (Design §10.8). Each non-final state has its own provider
 * payable account, so the money of an earning is always in exactly one of them.
 */
public enum EarningStatus {

	/** Work completed, still in its hold (dispute window). In {@code PROVIDER_PAYABLES_PENDING}. */
	PENDING,

	/** Eligible for payout. In {@code PROVIDER_PAYABLES_AVAILABLE}. */
	AVAILABLE,

	/** In a payout that is not confirmed yet. In {@code PROVIDER_PAYABLES_IN_PAYOUT}. */
	IN_PAYOUT,

	/** Paid out to the provider. Final. */
	PAID,

	/** Cancelled before payout, for example after a dispute; the accrual is undone. Final. */
	REVERSED

}

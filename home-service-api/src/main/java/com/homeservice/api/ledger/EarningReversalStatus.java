package com.homeservice.api.ledger;

/** The states of a request to reverse an earning (ledger.yaml, REVERSAL; {@link EarningReversalTransitions}). */
public enum EarningReversalStatus {

	/** Waiting for a checker; the earning is not released or put in a payout meanwhile. */
	PENDING_APPROVAL,

	/** Approved by a checker: the earning is REVERSED. Final. */
	APPROVED,

	/** Rejected by a checker: the earning was left as it was. Final. */
	REJECTED

}

package com.homeservice.api.ledger;

/** The states of a payout batch (ledger.yaml, PAYOUT BATCH STATES; {@link PayoutBatchTransitions}). */
public enum PayoutBatchStatus {

	/** Created by the maker; its earnings are IN_PAYOUT; waiting for a checker. */
	PENDING_APPROVAL,

	/** Approved by the checker; not started yet. */
	APPROVED,

	/** Transfers requested, or the bank file exported; waiting for the items' results. */
	PROCESSING,

	/** Every item PAID or FAILED. Final. */
	COMPLETED,

	/** Rejected by the checker; every item CANCELLED. Final. */
	REJECTED,

	/** An approved BANK_FILE batch cancelled before its file was ever exported. Final. */
	CANCELLED

}

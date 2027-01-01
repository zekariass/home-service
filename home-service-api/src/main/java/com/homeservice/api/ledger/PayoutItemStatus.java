package com.homeservice.api.ledger;

/** The states of a payout item (ledger.yaml, PAYOUT ITEM STATES; {@link PayoutItemTransitions}). */
public enum PayoutItemStatus {

	/** In the batch, not sent yet. */
	PENDING,

	/** Committed for sending (in the exported bank file, or its transfer's dispatch record committed). */
	SENT,

	/** Confirmed paid. Final. */
	PAID,

	/** Confirmed not paid: its earnings are AVAILABLE again and its tips owed again. Final. */
	FAILED,

	/** Its batch was rejected or cancelled before anything was sent. Final. */
	CANCELLED

}

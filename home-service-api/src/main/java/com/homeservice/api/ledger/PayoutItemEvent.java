package com.homeservice.api.ledger;

/** The events that move a payout item; see {@link PayoutItemTransitions#TABLE}. */
public enum PayoutItemEvent {

	/** The item is committed for sending. */
	SEND,

	/** The batch was rejected or cancelled before the item was sent. */
	CANCEL,

	/** The payment is confirmed. */
	CONFIRM_PAID,

	/** The payment is confirmed not made. */
	FAIL

}

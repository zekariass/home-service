package com.homeservice.api.ledger;

/**
 * Why a payout item FAILED (ledger.yaml PayoutFailureCode), for the client's own text; never the
 * channel's or the bank's own message.
 */
public enum PayoutFailureCode {

	/** The account does not exist or cannot receive: the provider should check their payout method. */
	DESTINATION_INVALID,

	/** The channel or bank refused it for another reason. */
	REJECTED,

	/** Anything else. */
	OTHER

}

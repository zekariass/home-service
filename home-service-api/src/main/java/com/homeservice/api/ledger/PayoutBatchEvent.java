package com.homeservice.api.ledger;

/** The events that move a payout batch; see {@link PayoutBatchTransitions#TABLE}. */
public enum PayoutBatchEvent {

	/** The checker approves the batch. */
	APPROVE,

	/** The checker rejects the batch, with a note. */
	REJECT,

	/** The batch starts: its bank file is exported (BANK_FILE), or its transfers are requested. */
	START,

	/** An approved BANK_FILE batch never exported is cancelled, with a note. */
	CANCEL,

	/** The last item became PAID or FAILED. */
	COMPLETE

}

package com.homeservice.api.billing;

/**
 * The events of the invoice transition table. The rows are listed in the table's documentation
 * ({@code InvoiceLifecycle}).
 */
public enum InvoiceEvent {

	/** A draft is issued: it gets its number and due dates. */
	ISSUE,

	/** A draft is discarded without being issued. */
	DISCARD,

	/** The due date passed (timer). */
	BECOME_DUE,

	/** The grace period after the due date ended with something still owed (timer). */
	BECOME_OVERDUE,

	/** A payment was allocated and something is still owed. */
	RECORD_PART_PAYMENT,

	/** A payment or credit note left nothing owed, and something was paid. */
	SETTLE,

	/** A credit note left nothing owed, and nothing was paid. */
	CANCEL_BY_CREDIT,

	/** Finance gives up on an overdue invoice. */
	WRITE_OFF

}

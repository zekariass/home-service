package com.homeservice.api.billing;

/**
 * Where an invoice is in its own lifecycle (Design §8.5). Changed only through the invoice's
 * transition table ({@code InvoiceLifecycle}); see {@link InvoiceEvent}.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 4): the design
 * names the statuses but not when an invoice is "due" rather than "overdue". Built: an issued
 * invoice becomes {@link #DUE} on its due date and {@link #OVERDUE} when the grace period after it
 * ends, so the grace period of Design §6.3 is the time an invoice spends due.
 */
public enum InvoiceStatus {

	/** Being prepared: it has its lines but no number, and is not owed yet. */
	DRAFT,

	/** Numbered and sent; payment is not due yet. From here on it is never edited. */
	ISSUED,

	/** Its due date has passed, within the grace period. */
	DUE,

	/** Still unpaid when the grace period ended. */
	OVERDUE,

	/** Some of it is paid, the rest is not due yet or still in the grace period. */
	PARTLY_PAID,

	/** Settled: what it owes after credit notes is paid. */
	PAID,

	/** A discarded draft, or an issued invoice credited in full before anything was paid. */
	VOID,

	/** Given up as uncollectable. */
	WRITTEN_OFF;

	/** Whether a payment can be allocated to an invoice in this status. */
	public boolean acceptsPayment() {
		return this == ISSUED || this == DUE || this == OVERDUE || this == PARTLY_PAID;
	}

	/**
	 * Whether a credit note can be issued against an invoice in this status: one that still owes
	 * something. A credit note reduces only what is still owed; credit against money already paid
	 * waits for the refund flow (open question 6).
	 */
	public boolean acceptsCreditNote() {
		return acceptsPayment();
	}

}

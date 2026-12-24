package com.homeservice.api.billing;

/** What an invoice is for (Design §4.3, §10.11). */
public enum InvoiceKind {

	/**
	 * One period of the agreement's billing schedule: the one-time order, a plan's cycle or a
	 * placement's month.
	 */
	PERIOD,

	/** An extra charge on the agreement: overtime, an extension, a late-cancellation fee, damage recovery. */
	ADDITIONAL

}

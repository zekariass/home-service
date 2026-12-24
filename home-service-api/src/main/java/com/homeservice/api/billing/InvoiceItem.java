package com.homeservice.api.billing;

/**
 * What an invoice line charges for. Clients show it in the customer's language; the backend never
 * sends display text for it.
 */
public enum InvoiceItem {

	/** Visits (occurrences) of a one-time order or recurring plan, at the agreed price per visit. */
	VISIT,

	/** A placement's monthly fee. */
	MONTHLY_FEE,

	/** Overtime on a visit (Design §6.6). */
	OVERTIME,

	/** An approved extension of a visit (Design §6.6). */
	EXTENSION,

	/** A late-cancellation fee (Design §10.7). */
	LATE_CANCELLATION_FEE,

	/** Damage recovery. */
	DAMAGE_RECOVERY

}

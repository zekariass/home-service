package com.homeservice.api.billing;

/**
 * What an invoice line charges for. Clients show it in the customer's language; the backend never
 * sends display text for it.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/34, open question 11): there is no
 * tax line. A line charges the agreed price as the price snapshot gave it (pricing's tax lines,
 * Design §5.2); the VAT breakdown, tax registration number and receipt format an invoice must show
 * (Design §10.5, §10.11, §19 question 6) wait for the market's tax advice.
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

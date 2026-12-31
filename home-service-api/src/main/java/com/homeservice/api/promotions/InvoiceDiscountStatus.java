package com.homeservice.api.promotions;

/**
 * A discount's lifecycle (promotions.yaml InvoiceDiscountStatus). Changed only through
 * {@link InvoiceDiscountLifecycle#TABLE}.
 */
public enum InvoiceDiscountStatus {

	/** Reserved at checkout, removable, lapses at its hold time. */
	HELD,

	/** A credit note on the invoice, permanent. */
	APPLIED,

	/** Given back (with its release reason). */
	RELEASED,

	/** An applied credit discount whose credited share came back as credit (Q12, P1.Q1b). */
	RESTORED

}

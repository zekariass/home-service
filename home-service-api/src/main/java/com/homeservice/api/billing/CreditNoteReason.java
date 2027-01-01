package com.homeservice.api.billing;

/** Why a credit note was issued (Design §10.11). */
public enum CreditNoteReason {

	/** The money side of a partial refund (Design §10.7). */
	PARTIAL_REFUND,

	/** A goodwill credit. */
	GOODWILL,

	/** A placement's gap in cover (Design §4.2). */
	PLACEMENT_GAP,

	/** A correction of a mistake on the invoice. */
	CORRECTION,

	/**
	 * A promotion code's discount, issued when a payment attempt starts (contract promotions.yaml,
	 * "WHERE A DISCOUNT APPEARS"). Platform-funded: it never lowers provider pay.
	 */
	PROMOTION_CODE,

	/**
	 * A customer's service credit, issued when a payment attempt starts (contract promotions.yaml,
	 * "WHERE A DISCOUNT APPEARS"). Platform-funded: it never lowers provider pay, and credit never
	 * becomes cash.
	 */
	SERVICE_CREDIT

}

package com.homeservice.api.billing;

/**
 * The checkout screen to show, derived on every read from the invoice's balance and the attempts
 * that are not final (contract {@code billing.yaml}, "CHECKOUT STATE"). Not a status domain: it is
 * never stored.
 */
public enum CheckoutState {

	/** The invoice owes and nothing is in progress: show the methods. */
	PAYABLE,

	/** An attempt on an unpaid single-invoice intent of the invoice is not final. */
	IN_PROGRESS,

	/** The invoice is paid, or a confirmed payment for it is being allocated. */
	PAID,

	/** Nothing can be paid now; {@link NotPayableReason} says why. */
	NOT_PAYABLE

}

package com.homeservice.api.billing;

/** Why a checkout is {@link CheckoutState#NOT_PAYABLE}. */
public enum NotPayableReason {

	/** The balance is zero without a payment here (for example credited in full). */
	NOTHING_OWED,

	/** The invoice is VOID or WRITTEN_OFF. */
	INVOICE_CLOSED,

	/** The open intent has had all its attempts, or a payment link has used its own caps. */
	ATTEMPTS_EXHAUSTED,

	/** The market offers no payment method for this amount. */
	NO_METHOD_AVAILABLE,

	/** An open payment intent that covers more than this invoice holds it. */
	IN_COMBINED_PAYMENT

}

package com.homeservice.api.billing;

/**
 * The events of the payment intent transition table. The rows are listed in the table's
 * documentation ({@code PaymentIntentLifecycle}).
 */
public enum PaymentIntentEvent {

	/** An attempt's success was confirmed by the gateway, server-side. */
	PAY,

	/** The intent's expiry passed (timer). */
	EXPIRE,

	/** Billing allocated the payment to the intent's invoices. */
	ALLOCATE,

	/** Billing refused to allocate the payment. */
	REFUSE_ALLOCATION,

	/** Its invoice no longer owes what it pays: a checkout replaces it. */
	CANCEL

}

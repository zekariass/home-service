package com.homeservice.api.billing;

/** How a payment attempt was started. */
public enum PaymentAttemptChannel {

	/** By the payer, signed in (or through billing's Java API). */
	SIGNED_IN,

	/** Through a payment link. */
	PAYMENT_LINK

}

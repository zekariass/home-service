package com.homeservice.api.billing;

/**
 * Where a payment attempt is in its lifecycle (Design §8.5, §10.1). Changed only through the
 * attempt's transition table ({@code PaymentAttemptLifecycle}); see {@link PaymentAttemptEvent}.
 * <p>
 * Only a gateway confirmation, checked server-side (a verified webhook followed by a verify call),
 * moves an attempt to {@link #SUCCEEDED} or {@link #FAILED}; a client redirect or success screen
 * never does (Design §10.1 step 5).
 */
public enum PaymentAttemptStatus {

	/**
	 * Recorded, and the gateway is being asked to start the payment (or the answer was lost). A retry
	 * with the same idempotency key asks again with the same gateway idempotency key.
	 */
	CREATED,

	/** The gateway started the payment; waiting for the customer and the gateway's confirmation. */
	PENDING,

	/** The gateway confirmed the payment, and it is the intent's one success. Final. */
	SUCCEEDED,

	/** The gateway refused or failed the payment. A later confirmed success still counts. */
	FAILED,

	/**
	 * The gateway confirmed the payment, but another attempt of the intent had already succeeded:
	 * the customer paid twice, and this money must go back (refund flow, open question). Final.
	 */
	DUPLICATE

}

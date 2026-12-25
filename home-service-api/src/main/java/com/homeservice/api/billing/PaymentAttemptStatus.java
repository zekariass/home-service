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
	DUPLICATE,

	/**
	 * The gateway still had no record of the attempt on the verify timer's last try, long after the
	 * customer could have approved it ({@code confirm-not-found}): it can never be paid. A later
	 * confirmed success still counts.
	 */
	EXPIRED;

	/**
	 * Whether the attempt is still waiting for the customer: recorded or started at the gateway, and
	 * not yet confirmed. An earlier attempt in one of these states makes a new start warn first
	 * ({@code earlier-payment-awaiting}).
	 */
	public boolean awaitsCustomer() {
		return this == CREATED || this == PENDING;
	}

	/**
	 * Whether the customer has acted and money may be moving, so a new attempt must wait
	 * ({@code payment-in-progress}). None of today's states says so: the gateway interface reports
	 * only pending, succeeded, failed and not found. The design's PROCESSING and VERIFICATION_PENDING
	 * (contract {@code billing.yaml}, follow-up of P1.D1) will.
	 */
	public boolean moneyMayBeMoving() {
		return false;
	}

	/** Whether the customer's waiting screen is done with it: every state but those not final. */
	public boolean isFinal() {
		return !awaitsCustomer() && !moneyMayBeMoving();
	}

}

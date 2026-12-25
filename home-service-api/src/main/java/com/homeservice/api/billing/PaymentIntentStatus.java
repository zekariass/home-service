package com.homeservice.api.billing;

/**
 * Where a payment intent is in its lifecycle (Design §8.5, §10.1). Changed only through the
 * intent's transition table ({@code PaymentIntentLifecycle}); see {@link PaymentIntentEvent}.
 */
public enum PaymentIntentStatus {

	/** Waiting to be paid: attempts can start. */
	OPEN,

	/**
	 * Its expiry passed without a successful attempt: no new attempt starts. A success the gateway
	 * confirms later for an attempt started before still pays it.
	 */
	EXPIRED,

	/** One attempt succeeded, confirmed server-side; the payment is being allocated to the invoices. */
	PAID,

	/** Paid and allocated to its invoices. Final. */
	ALLOCATED,

	/**
	 * Paid, but billing refused the allocation (for example an invoice was settled or voided in the
	 * meantime): finance must look at it. Final until that workflow exists (open question).
	 */
	ALLOCATION_REFUSED,

	/**
	 * Its invoice no longer owes what it pays (credited, voided or paid another way), so a checkout
	 * replaced it with a new intent for what is owed now. A success the gateway confirms later for an
	 * attempt started before still pays it (and billing then refuses the allocation, for finance).
	 */
	CANCELLED;

	/** Whether an attempt of the intent has succeeded. */
	public boolean isPaid() {
		return this == PAID || this == ALLOCATED || this == ALLOCATION_REFUSED;
	}

}

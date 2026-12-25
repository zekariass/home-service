package com.homeservice.api.billing;

/**
 * The record types of payments in the status history ({@code StatusHistory}), timer targets and
 * ledger references, for example
 * {@code statusHistory.timeline(marketId, PaymentRecords.PAYMENT_INTENT, intentId)}.
 */
public final class PaymentRecords {

	/** A payment intent. */
	public static final String PAYMENT_INTENT = "billing.payment-intent";

	/** A payment attempt. */
	public static final String PAYMENT_ATTEMPT = "billing.payment-attempt";

	/** A payment link (its ID, never its token). */
	public static final String PAYMENT_LINK = "billing.payment-link";

	/**
	 * A payment: the successful attempt of an intent, by its ID. Ledger entries and invoice
	 * allocations reference it.
	 */
	public static final String PAYMENT = "billing.payment";

	private PaymentRecords() {
	}

}

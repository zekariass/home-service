package com.homeservice.api.billing;

/**
 * The record types this module writes to the status history ({@code StatusHistory}), the audit
 * log, and uses as timer targets, for example
 * {@code statusHistory.timeline(marketId, BillingRecords.INVOICE, invoiceId)}.
 */
public final class BillingRecords {

	/** An invoice. */
	public static final String INVOICE = "billing.invoice";

	/** A credit note. */
	public static final String CREDIT_NOTE = "billing.credit-note";

	/** A billing schedule. */
	public static final String BILLING_SCHEDULE = "billing.billing-schedule";

	private BillingRecords() {
	}

}

package com.homeservice.api.billing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A payment intent (Design §10.1): what one payer pays for one or more invoices.
 *
 * @param id the intent's ID
 * @param status where it is in its lifecycle
 * @param payerCustomerId who pays
 * @param amount the fixed amount, the sum of the invoice shares
 * @param expiresAt when it expires if it is not paid
 * @param paidAttemptId the attempt that paid it, once paid: the payment's ID
 * @param paidAt when the success was confirmed
 * @param allocationRefusal why billing refused the allocation, if it did
 * @param invoices the invoices it pays, and how much of each
 * @param version the optimistic-lock version
 */
public record PaymentIntentView(UUID id, PaymentIntentStatus status, UUID payerCustomerId, Money amount,
		Instant expiresAt, @Nullable UUID paidAttemptId, @Nullable Instant paidAt, @Nullable String allocationRefusal,
		List<InvoiceShare> invoices, long version) {

	public PaymentIntentView {
		invoices = List.copyOf(invoices);
	}

	/** The intent's currency. */
	public String currency() {
		return amount.currency();
	}

	/** Without the amounts. */
	@Override
	public String toString() {
		return "PaymentIntentView[id=" + id + ", status=" + status + ", invoices=" + invoices.size() + "]";
	}

	/** How much of one invoice the intent pays. */
	public record InvoiceShare(UUID invoiceId, Money amount) {

		@Override
		public String toString() {
			return "InvoiceShare[invoiceId=" + invoiceId + "]";
		}

	}

}

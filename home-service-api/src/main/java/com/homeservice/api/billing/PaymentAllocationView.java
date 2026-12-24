package com.homeservice.api.billing;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * The part of one payment that settles one invoice.
 *
 * @param paymentId the payment (payment module, P0.28)
 * @param invoiceId the invoice
 * @param amount the part of the payment allocated to the invoice
 * @param allocatedAt when it was allocated
 */
public record PaymentAllocationView(UUID paymentId, UUID invoiceId, Money amount, Instant allocatedAt) {

	/** Without the amount. */
	@Override
	public String toString() {
		return "PaymentAllocationView[paymentId=" + paymentId + ", invoiceId=" + invoiceId + "]";
	}

}

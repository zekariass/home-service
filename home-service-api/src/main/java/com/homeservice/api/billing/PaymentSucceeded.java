package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A payment intent was paid: one of its attempts succeeded, confirmed server-side by the gateway
 * (Design §10.1 step 6). Its allocation to the invoices follows ({@link PaymentAllocated}, then the
 * invoices' {@link InvoiceStatusChanged}); receipts and notifications listen here.
 *
 * @param paymentId the payment, which is the successful attempt's ID: the ID its invoice
 * allocations and ledger entries carry
 */
public record PaymentSucceeded(UUID eventId, UUID marketId, UUID intentId, UUID paymentId, String gateway,
		List<UUID> invoiceIds) implements MarketEvent {

	public PaymentSucceeded {
		invoiceIds = List.copyOf(invoiceIds);
	}

}

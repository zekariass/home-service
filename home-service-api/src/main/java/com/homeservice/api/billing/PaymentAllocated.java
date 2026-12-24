package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A payment was allocated to invoices. */
public record PaymentAllocated(UUID eventId, UUID marketId, UUID paymentId, List<UUID> invoiceIds)
		implements MarketEvent {

	public PaymentAllocated {
		invoiceIds = List.copyOf(invoiceIds);
	}

}

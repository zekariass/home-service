package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An invoice moved through its transition table. A move to {@link InvoiceStatus#OVERDUE} is the
 * unpaid-past-grace signal of Design §6.3, on which recurring plans pause (Plan P1.R1).
 */
public record InvoiceStatusChanged(UUID eventId, UUID marketId, UUID invoiceId, UUID agreementId, InvoiceStatus from,
		InvoiceStatus to, InvoiceEvent event) implements MarketEvent {

}

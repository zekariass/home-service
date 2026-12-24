package com.homeservice.api.billing;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An invoice was issued: it has its number and is owed. The payment module (P0.28) raises a
 * payment intent against it; communications tells the payer.
 */
public record InvoiceIssued(UUID eventId, UUID marketId, UUID invoiceId, UUID agreementId, InvoiceKind kind,
		Instant dueAt) implements MarketEvent {

}

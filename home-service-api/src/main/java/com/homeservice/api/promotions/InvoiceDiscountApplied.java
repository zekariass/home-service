package com.homeservice.api.promotions;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A held discount became a credit note on its invoice, when a payment attempt started (billing has
 * issued the credit note in the same transaction). IDs only, never the code or an amount.
 */
public record InvoiceDiscountApplied(UUID eventId, UUID marketId, UUID discountId, UUID invoiceId,
		UUID creditNoteId) implements MarketEvent {

}

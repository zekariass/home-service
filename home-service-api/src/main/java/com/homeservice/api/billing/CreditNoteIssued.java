package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A credit note was issued against an invoice. */
public record CreditNoteIssued(UUID eventId, UUID marketId, UUID creditNoteId, UUID invoiceId,
		CreditNoteReason reason) implements MarketEvent {

}

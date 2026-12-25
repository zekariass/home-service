package com.homeservice.api.booking;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An offer version's status changed (every row of the offer-version transition table), published
 * in the transaction that changed it. IDs and statuses only. The communications module will send
 * the customer the offer link from the SENT transition (Follow-ups).
 */
public record OfferVersionStatusChanged(UUID eventId, UUID marketId, UUID offerId, UUID requestId, UUID customerId,
		int offerVersion, OfferStatus previousStatus, OfferStatus newStatus) implements MarketEvent {

}

package com.homeservice.api.booking;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A customer accepted an offer version, which created its agreement and first invoice. Published
 * once, in the acceptance's transaction.
 */
public record OfferAccepted(UUID eventId, UUID marketId, UUID offerId, int offerVersion, UUID requestId,
		UUID agreementId, UUID invoiceId) implements MarketEvent {

}

package com.homeservice.api.promotions;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A grant expired: what remained of it was forfeited. IDs only. */
public record ServiceCreditExpired(UUID eventId, UUID marketId, UUID grantId, UUID customerId)
		implements MarketEvent {

}

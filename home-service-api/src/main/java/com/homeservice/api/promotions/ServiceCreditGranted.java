package com.homeservice.api.promotions;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A grant became spendable (ACTIVE). IDs and the source only, never an amount or a note. */
public record ServiceCreditGranted(UUID eventId, UUID marketId, UUID grantId, UUID customerId,
		ServiceCreditSource source) implements MarketEvent {

}

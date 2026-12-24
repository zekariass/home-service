package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A payment intent moved through its transition table. */
public record PaymentIntentStatusChanged(UUID eventId, UUID marketId, UUID intentId, PaymentIntentStatus from,
		PaymentIntentStatus to, PaymentIntentEvent event) implements MarketEvent {

}

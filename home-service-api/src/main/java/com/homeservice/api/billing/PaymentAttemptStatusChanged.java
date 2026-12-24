package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A payment attempt moved through its transition table. */
public record PaymentAttemptStatusChanged(UUID eventId, UUID marketId, UUID intentId, UUID attemptId,
		PaymentAttemptStatus from, PaymentAttemptStatus to, PaymentAttemptEvent event) implements MarketEvent {

}

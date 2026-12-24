package com.homeservice.api.billing.payment;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Billing's own trigger to verify one attempt server-side with its gateway, published when a
 * verified webhook about it was processed or the customer came back from the checkout. The verify
 * call runs in a listener, after commit and outside any transaction. Internal to billing.
 *
 * @param cause what asked for it, for example {@code webhook} or {@code customer-return}
 */
public record PaymentVerificationRequested(UUID eventId, UUID marketId, UUID attemptId, String cause)
		implements MarketEvent {

}

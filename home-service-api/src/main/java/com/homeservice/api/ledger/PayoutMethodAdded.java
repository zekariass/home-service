package com.homeservice.api.ledger;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider added a payout method, published after commit, so the communications module can send
 * the security notice (ledger.yaml COOLING-OFF; Follow-ups). IDs only: the notice reads the masked
 * method through {@link PayoutMethodService}, and no account detail is ever in an event.
 */
public record PayoutMethodAdded(UUID eventId, UUID marketId, UUID payoutMethodId, UUID providerId)
		implements MarketEvent {

}

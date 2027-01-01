package com.homeservice.api.ledger;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An earning changed state, published after commit on every transition (ledger.yaml, EVENTS AND
 * AUDIT), so the communications module can tell the provider. IDs and codes only, never amounts.
 */
public record EarningStatusChanged(UUID eventId, UUID marketId, UUID earningId, UUID providerId, EarningStatus from,
		EarningStatus to) implements MarketEvent {

}

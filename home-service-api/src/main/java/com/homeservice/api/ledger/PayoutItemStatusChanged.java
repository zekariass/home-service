package com.homeservice.api.ledger;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A payout item was created ({@code from} null) or changed state, published after commit
 * (ledger.yaml PAYOUTS, EVENTS AND AUDIT), so the communications module can tell the provider. IDs
 * and codes only: no amounts, no account details.
 */
public record PayoutItemStatusChanged(UUID eventId, UUID marketId, UUID itemId, UUID batchId, UUID providerId,
		@Nullable PayoutItemStatus from, PayoutItemStatus to) implements MarketEvent {

}

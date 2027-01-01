package com.homeservice.api.ledger;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A payout batch was created ({@code from} null) or changed state, published after commit
 * (ledger.yaml PAYOUTS, EVENTS AND AUDIT), so Admin can refresh. IDs and codes only: no amounts, no
 * account details.
 */
public record PayoutBatchStatusChanged(UUID eventId, UUID marketId, UUID batchId, @Nullable PayoutBatchStatus from,
		PayoutBatchStatus to) implements MarketEvent {

}

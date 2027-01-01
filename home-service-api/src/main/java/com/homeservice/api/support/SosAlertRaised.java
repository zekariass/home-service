package com.homeservice.api.support;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider raised a new SOS alert (support.yaml EVENTS): published in the raise's transaction,
 * delivered after commit, for support's own listeners once staff can be notified (Q13). IDs only:
 * never the location.
 * @param providerId the account's provider record, or null when it has none
 */
public record SosAlertRaised(UUID eventId, UUID marketId, UUID alertId, @Nullable UUID providerId)
		implements MarketEvent {
}

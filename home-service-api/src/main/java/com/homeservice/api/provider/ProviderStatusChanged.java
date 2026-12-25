package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A provider's status changed (provider.yaml, "Events"). IDs and statuses only. */
public record ProviderStatusChanged(UUID eventId, UUID marketId, UUID providerId, ProviderStatus from,
		ProviderStatus to) implements MarketEvent {
}

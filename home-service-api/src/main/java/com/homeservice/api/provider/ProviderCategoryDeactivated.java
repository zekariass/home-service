package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A provider is no longer activated for a category (provider.yaml, "Events"). */
public record ProviderCategoryDeactivated(UUID eventId, UUID marketId, UUID providerId, String categoryCode)
		implements MarketEvent {
}

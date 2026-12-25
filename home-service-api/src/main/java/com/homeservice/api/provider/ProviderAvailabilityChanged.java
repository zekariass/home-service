package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider's availability calendar changed: the weekly pattern was replaced, an exception was
 * added or removed, or approved leave began to exist or was cancelled (provider.yaml "Leave
 * request"; assignment.yaml "Committed work when the provider or their time changes"). IDs only:
 * a listener reads the calendar again through {@link ProviderAvailabilityQuery}.
 */
public record ProviderAvailabilityChanged(UUID eventId, UUID marketId, UUID providerId) implements MarketEvent {
}

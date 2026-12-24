package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A verified document enters its expiry warning window: the provider and provider success are to
 * be notified (provider.yaml, "Document expiry"; the communications module, Follow-ups). IDs only.
 */
public record ProviderDocumentExpiryWarningDue(UUID eventId, UUID marketId, UUID providerId, UUID documentId)
		implements MarketEvent {
}

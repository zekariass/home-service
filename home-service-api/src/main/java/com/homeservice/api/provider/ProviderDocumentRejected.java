package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Staff rejected a document; the provider is to be notified with the message written for them,
 * which the communications module reads through this module (Follow-ups). IDs only.
 */
public record ProviderDocumentRejected(UUID eventId, UUID marketId, UUID providerId, UUID documentId)
		implements MarketEvent {
}

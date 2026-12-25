package com.homeservice.api.assignment;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A redraw of a provider's search point was refused by the yearly cap
 * ({@code providerSearchPointRedrawsPerYear}, Q20): the provider is left out of every candidate
 * search until staff review the point (assignment.yaml, CANDIDATE SEARCH, EVENTS), for the operations
 * notification. The provider's ID only, never coordinates.
 */
public record ProviderSearchPointReviewRequired(UUID eventId, UUID marketId, UUID providerId)
		implements MarketEvent {
}

package com.homeservice.api.assignment;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A hold stopped holding a provider's time: it was RELEASED, EXPIRED or CONVERTED (assignment.yaml,
 * EVENTS), so booking can show it. IDs and codes only.
 *
 * @param ownerId the opaque ID of what held the time: the booking offer's ID for OFFER_VERSION, the
 * assignment's ID for ASSIGNMENT
 */
public record ProviderHoldEnded(UUID eventId, UUID marketId, UUID holdId, ProviderHoldOwnerType ownerType,
		UUID ownerId, ProviderHoldStatus status) implements MarketEvent {
}

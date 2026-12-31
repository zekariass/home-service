package com.homeservice.api.training;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider was awarded a certification level for a skill (training.yaml, "Events"): published
 * after commit, IDs and codes only. The provider module's own {@code ProviderEligibilityChanged}
 * follows from the level it sets.
 */
public record CertificationAwarded(UUID eventId, UUID marketId, UUID providerId, String skillCode, String levelCode,
		UUID awardId) implements MarketEvent {
}

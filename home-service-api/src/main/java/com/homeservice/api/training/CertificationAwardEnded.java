package com.homeservice.api.training;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider's certification award was revoked or expired (training.yaml, "Events"): published
 * after commit, IDs and codes only.
 */
public record CertificationAwardEnded(UUID eventId, UUID marketId, UUID providerId, String skillCode,
		String levelCode, UUID awardId) implements MarketEvent {
}

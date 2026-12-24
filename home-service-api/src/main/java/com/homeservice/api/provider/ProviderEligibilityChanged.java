package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * The eligibility of an ACTIVE or SUSPENDED provider may have changed without a status change: a
 * stage outcome or the skills were recorded, a document a stage rests on expired, or one was
 * revoked (provider.yaml, "Events", Q26). It carries no stage, outcome or cause, so no vetting or
 * health data reaches the outbox; a listener asks {@link ProviderEligibilityService} again.
 */
public record ProviderEligibilityChanged(UUID eventId, UUID marketId, UUID providerId) implements MarketEvent {
}

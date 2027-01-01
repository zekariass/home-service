package com.homeservice.api.training;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider's completion of a module was withdrawn, because the attempt or sign-off it rested on
 * was voided (training.yaml "Events"). IDs only.
 */
public record TrainingCompletionWithdrawn(UUID eventId, UUID marketId, UUID providerId, UUID moduleId,
		UUID completionId) implements MarketEvent {
}

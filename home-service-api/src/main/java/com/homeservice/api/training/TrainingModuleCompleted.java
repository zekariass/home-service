package com.homeservice.api.training;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider completed a module (training.yaml, "Events"): published after commit, IDs only, no
 * score. Support resolves the module's code through {@link TrainingCompletions} (support.yaml).
 */
public record TrainingModuleCompleted(UUID eventId, UUID marketId, UUID providerId, UUID moduleId,
		UUID completionId) implements MarketEvent {
}

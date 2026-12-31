package com.homeservice.api.training;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A skill's certification path was replaced: providers whose completions now meet one of its
 * levels are awarded it after commit, by the training module's own listener (training.yaml
 * "COMPLETIONS, CERTIFICATION PATHS AND AWARDS"). Codes and numbers only.
 */
public record CertificationPathChanged(UUID eventId, UUID marketId, String skillCode, int pathVersion)
		implements MarketEvent {
}

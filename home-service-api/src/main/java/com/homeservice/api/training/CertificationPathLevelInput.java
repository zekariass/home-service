package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One level of a certification path as staff set it (training.yaml CertificationPathLevelInput).
 * @param requiredModuleIds the modules this level adds to those of the lower levels
 * @param validForMonths how long an award of the level is valid; null for no expiry (Q6)
 */
public record CertificationPathLevelInput(String levelCode, List<UUID> requiredModuleIds,
		@Nullable Integer validForMonths) {

	public CertificationPathLevelInput {
		requiredModuleIds = List.copyOf(requiredModuleIds);
	}

}

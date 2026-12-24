package com.homeservice.api.provider;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** A provider in a staff list: no phone number, photo or location. */
public record ProviderSummaryView(UUID id, String reference, ProviderStatus status,
		@Nullable PipelineStage currentStage, String fullName, String firstName, ApplicationChannel applicationChannel,
		List<String> appliedCategoryCodes, List<String> activeCategoryCodes, @Nullable UUID homeZoneId,
		Instant createdAt) {

	@Override
	public String toString() {
		return "ProviderSummaryView[id=" + id + "]";
	}

}

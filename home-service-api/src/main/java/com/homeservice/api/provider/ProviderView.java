package com.homeservice.api.provider;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider record as staff see it, with what the caller may not see already left out and listed
 * in {@code withheld} (provider.yaml, "Personal and sensitive data"). Never the home location's
 * coordinates. Holds personal data: never log it.
 */
public record ProviderView(UUID id, String reference, ProviderStatus status, @Nullable String statusReason,
		Instant statusChangedAt, ApplicationChannel applicationChannel, @Nullable UUID accountId, String fullName,
		String firstName, String phoneNumber, List<String> languages, @Nullable Integer yearsOfExperience,
		List<String> appliedCategoryCodes, List<UUID> preferredZoneIds, List<UUID> coverageZoneIds,
		boolean hasHomeLocation, @Nullable UUID homeZoneId, List<ProviderSkillView> skills,
		List<CategoryActivationView> categoryActivations, @Nullable PipelineStage currentStage,
		List<StageRecordView> stages, List<CheckView> checks, List<WithheldSection> withheld, Instant createdAt,
		ProviderActor createdBy, Instant updatedAt, long lockVersion) {

	@Override
	public String toString() {
		return "ProviderView[id=" + id + "]";
	}

}

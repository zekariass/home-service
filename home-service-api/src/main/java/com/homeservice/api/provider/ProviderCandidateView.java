package com.homeservice.api.provider;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * What assignment's candidate search needs of a provider record (assignment.yaml, P1.C0-C):
 * status, active categories, skills, languages and coverage. Eligibility per service is
 * {@link ProviderEligibilityService}; the home location, for distance, is
 * {@link ProviderDirectory#homeLocation}. No phone number, full name or coordinates.
 */
public record ProviderCandidateView(UUID id, String reference, ProviderStatus status, String firstName,
		List<String> languages, @Nullable Integer yearsOfExperience, List<String> activeCategoryCodes,
		List<String> skillCodes, List<UUID> coverageZoneIds, @Nullable UUID homeZoneId) {
}

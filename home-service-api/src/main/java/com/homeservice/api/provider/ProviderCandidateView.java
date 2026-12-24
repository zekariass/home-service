package com.homeservice.api.provider;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * What assignment's candidate search needs of a provider record (assignment.yaml, P1.C0-C):
 * status, active categories, skills with their certification levels (for the CERTIFICATION score
 * and a service's minimum certification level), languages and coverage. Eligibility per service is
 * {@link ProviderEligibilityService}; the home location, for distance, is
 * {@link ProviderDirectory#homeLocation}. No phone number, full name or coordinates.
 * {@link #toString} leaves out the first name and languages.
 */
public record ProviderCandidateView(UUID id, String reference, ProviderStatus status, String firstName,
		List<String> languages, @Nullable Integer yearsOfExperience, List<String> activeCategoryCodes,
		List<Skill> skills, List<UUID> coverageZoneIds, @Nullable UUID homeZoneId) {

	/**
	 * A skill the provider holds, with the market's certification level recorded for it (none if
	 * no level is recorded).
	 */
	public record Skill(String skillCode, String categoryCode, @Nullable String certificationLevel) {
	}

	@Override
	public String toString() {
		return "ProviderCandidateView[id=" + this.id + ", reference=" + this.reference + ", status=" + this.status
				+ ", firstName=<redacted>, languages=<redacted>, yearsOfExperience=" + this.yearsOfExperience
				+ ", activeCategoryCodes=" + this.activeCategoryCodes + ", skills=" + this.skills
				+ ", coverageZoneIds=" + this.coverageZoneIds + ", homeZoneId=" + this.homeZoneId + "]";
	}

}

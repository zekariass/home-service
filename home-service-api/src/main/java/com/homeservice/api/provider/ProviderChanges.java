package com.homeservice.api.provider;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;

/**
 * Staff changes to a record: a null field is unchanged. {@code yearsOfExperience} and
 * {@code homeLocation} are removed with an empty {@link Optional}. Personal data: never log it.
 */
public record ProviderChanges(long lockVersion, @Nullable String reason, @Nullable String fullName,
		@Nullable String firstName, @Nullable String phoneNumber, @Nullable List<String> languages,
		@Nullable Optional<Integer> yearsOfExperience, @Nullable List<String> appliedCategoryCodes,
		@Nullable List<UUID> preferredZoneIds, @Nullable List<UUID> coverageZoneIds,
		@Nullable Optional<GeoPoint> homeLocation) {

	@Override
	public String toString() {
		return "ProviderChanges[lockVersion=" + lockVersion + "]";
	}

}

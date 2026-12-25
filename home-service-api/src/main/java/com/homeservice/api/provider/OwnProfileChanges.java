package com.homeservice.api.provider;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;

/**
 * The signed-in provider's changes to their own record (provider.yaml MyProviderProfileChanges): a
 * null field is unchanged; {@code yearsOfExperience} and {@code homeLocation} are removed with an
 * empty {@link Optional}. Personal data: never log it.
 */
public record OwnProfileChanges(long lockVersion, @Nullable String fullName, @Nullable String firstName,
		@Nullable List<String> languages, @Nullable Optional<Integer> yearsOfExperience,
		@Nullable List<String> appliedCategoryCodes, @Nullable List<UUID> preferredZoneIds,
		@Nullable Optional<GeoPoint> homeLocation) {

	@Override
	public String toString() {
		return "OwnProfileChanges[lockVersion=" + lockVersion + "]";
	}

}

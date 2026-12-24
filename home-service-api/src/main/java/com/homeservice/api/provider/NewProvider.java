package com.homeservice.api.provider;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;

/** An application staff record (Design §7.3 step 1). Personal data: never log it. */
public record NewProvider(ApplicationChannel applicationChannel, String fullName, String firstName,
		String phoneNumber, List<String> languages, @Nullable Integer yearsOfExperience,
		List<String> appliedCategoryCodes, List<UUID> preferredZoneIds, @Nullable GeoPoint homeLocation,
		@Nullable String note) {

	public NewProvider {
		languages = List.copyOf(languages);
		appliedCategoryCodes = List.copyOf(appliedCategoryCodes);
		preferredZoneIds = List.copyOf(preferredZoneIds);
	}

	@Override
	public String toString() {
		return "NewProvider[channel=" + applicationChannel + "]";
	}

}

package com.homeservice.api.provider;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;

/** The exact home location (Design §7.2). Personal data: never log it or show it to customers. */
public record HomeLocationView(GeoPoint location, @Nullable UUID zoneId, Instant updatedAt) {

	@Override
	public String toString() {
		return "HomeLocationView[zoneId=" + zoneId + "]";
	}

}

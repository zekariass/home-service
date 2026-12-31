package com.homeservice.api.fulfilment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The exact coordinates of a GPS fix (fulfilment.yaml AdminGpsFix), for staff with
 * {@code fulfilment.view-gps-fixes}. Personal data: never log it ({@link #toString} leaves the
 * coordinates out).
 * @param sourceId the check-in's ID
 */
public record GpsFixView(UUID fixId, UUID occurrenceId, GpsFixSource source, @Nullable UUID sourceId, BigDecimal latitude,
		BigDecimal longitude, Instant receivedAt, int accuracyMeters, Instant fixedAt, int distanceMeters,
		Instant retainedUntil) {

	@Override
	public String toString() {
		return "GpsFixView[fixId=" + this.fixId + ", occurrenceId=" + this.occurrenceId + "]";
	}

}

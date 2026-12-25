package com.homeservice.api.provider;

import java.time.Instant;
import java.util.Objects;

/** A time the provider is willing to work, as instants: {@code startsAt} inclusive, {@code endsAt} exclusive. */
public record AvailabilityWindow(Instant startsAt, Instant endsAt) {

	public AvailabilityWindow {
		Objects.requireNonNull(startsAt, "startsAt");
		Objects.requireNonNull(endsAt, "endsAt");
		if (!startsAt.isBefore(endsAt)) {
			throw new IllegalArgumentException("A window starts before it ends");
		}
	}

	/** Whether the window covers {@code from} to {@code to} entirely. */
	public boolean covers(Instant from, Instant to) {
		return !this.startsAt.isAfter(from) && !this.endsAt.isBefore(to);
	}

}

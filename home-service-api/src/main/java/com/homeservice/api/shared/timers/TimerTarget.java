package com.homeservice.api.shared.timers;

import java.util.UUID;

/**
 * The record a timer is about.
 *
 * @param type the owning module and record type, for example {@code booking.offer}
 * @param id the record's ID
 */
public record TimerTarget(String type, UUID id) {

	public TimerTarget {
		if (type.isBlank()) {
			throw new IllegalArgumentException("type must not be blank");
		}
	}

	public static TimerTarget of(String type, UUID id) {
		return new TimerTarget(type, id);
	}

}

package com.homeservice.api.markets;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Objects;

/**
 * One opening interval of the business week, in the market's local time.
 *
 * @param dayOfWeek the day
 * @param opensAt opening time, inclusive
 * @param closesAt closing time, exclusive, the same day
 * @param illustrative whether it is a placeholder rather than the market's real hours
 */
public record BusinessHoursInterval(DayOfWeek dayOfWeek, LocalTime opensAt, LocalTime closesAt, boolean illustrative) {

	public BusinessHoursInterval {
		Objects.requireNonNull(dayOfWeek, "dayOfWeek");
		if (!opensAt.isBefore(closesAt)) {
			throw new IllegalArgumentException("An interval opens before it closes: " + opensAt + " to " + closesAt);
		}
	}

}

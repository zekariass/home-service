package com.homeservice.api.provider;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * When the provider is willing to work, day by day (provider.yaml AvailabilityCalendar, Design
 * §8.6 "one availability source"): the weekly pattern, with exceptions and approved leave applied.
 * Committed occurrences, holds and travel buffers are the assignment module's, which subtracts them.
 * @param from the first local date, in {@code timeZone}
 * @param to the last local date, inclusive
 */
public record AvailabilityCalendarView(UUID providerId, ZoneId timeZone, LocalDate from, LocalDate to,
		List<Day> days) {

	public AvailabilityCalendarView {
		days = List.copyOf(days);
	}

	/** What decided a day: approved leave wins over a day off, which wins over changed hours and the pattern. */
	public enum DaySource {

		WEEKLY_PATTERN, CHANGED_HOURS, DAY_OFF, LEAVE

	}

	/** One local day and the windows of it, as instants; empty when the provider is not available. */
	public record Day(LocalDate date, DaySource source, List<AvailabilityWindow> windows) {

		public Day {
			windows = List.copyOf(windows);
		}

	}

}

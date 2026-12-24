package com.homeservice.api.markets;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** "Is this date a public holiday?", from holiday definitions, working out each year's dates once. */
final class HolidayDates implements Predicate<LocalDate> {

	private final List<PublicHolidayView> holidays;

	private final Map<Integer, Set<LocalDate>> byYear = new ConcurrentHashMap<>();

	HolidayDates(List<PublicHolidayView> holidays) {
		this.holidays = List.copyOf(holidays);
	}

	@Override
	public boolean test(LocalDate date) {
		return byYear.computeIfAbsent(date.getYear(), this::datesIn).contains(date);
	}

	private Set<LocalDate> datesIn(int year) {
		return holidays.stream().flatMap(holiday -> holiday.datesIn(year).stream()).collect(Collectors.toUnmodifiableSet());
	}

}

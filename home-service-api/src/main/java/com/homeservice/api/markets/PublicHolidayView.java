package com.homeservice.api.markets;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.calendar.EthiopianDate;

/**
 * A public holiday and the rule that dates it.
 *
 * @param code stable code, for example {@code MESKEL}
 * @param dateRule how its date is found each year
 * @param ruleMonth month of a fixed rule (Gregorian 1 to 12, Ethiopian 1 to 13); {@code null} when announced
 * @param ruleDay day of a fixed rule; {@code null} when announced
 * @param announcedDates the dates administrators have entered for an announced holiday
 * @param names translated names, ordered by language code
 */
public record PublicHolidayView(String code, HolidayDateRule dateRule, @Nullable Integer ruleMonth,
		@Nullable Integer ruleDay, Set<LocalDate> announcedDates, List<LocalizedName> names) {

	/**
	 * @throws IllegalArgumentException if the rule names a day that never exists (see
	 * {@link #requireValidRule})
	 */
	public PublicHolidayView {
		requireValidRule(code, dateRule, ruleMonth, ruleDay);
		announcedDates = Set.copyOf(announcedDates);
		names = List.copyOf(names);
	}

	/**
	 * Checks a date rule, as the {@code public_holidays} table's constraints do: a fixed rule has a
	 * month and a day that exists in some year (Gregorian: up to the month's length, 29 February
	 * allowed; Ethiopian: months 1 to 13, days up to 30, Pagume up to 6), an announced rule has
	 * neither. A mistyped rule is rejected rather than silently never occurring.
	 * @throws IllegalArgumentException if the rule is not valid
	 */
	public static void requireValidRule(String code, HolidayDateRule dateRule, @Nullable Integer ruleMonth,
			@Nullable Integer ruleDay) {
		Objects.requireNonNull(dateRule, "dateRule");
		if ((dateRule == HolidayDateRule.ANNOUNCED) != (ruleMonth == null) || (ruleMonth == null) != (ruleDay == null)) {
			throw new IllegalArgumentException(code + ": a fixed rule has a month and day, an announced one has neither");
		}
		if (ruleMonth == null || ruleDay == null) {
			return;
		}
		boolean valid = switch (dateRule) {
			case GREGORIAN_FIXED -> isGregorianMonthDay(ruleMonth, ruleDay);
			case ETHIOPIAN_FIXED -> ruleMonth >= 1 && ruleMonth <= 13 && ruleDay >= 1 && ruleDay <= (ruleMonth == 13 ? 6 : 30);
			case ANNOUNCED -> false;
		};
		if (!valid) {
			throw new IllegalArgumentException(
					code + ": " + dateRule + " month " + ruleMonth + " day " + ruleDay + " never exists");
		}
	}

	private static boolean isGregorianMonthDay(int month, int day) {
		try {
			MonthDay.of(month, day);
			return true;
		}
		catch (DateTimeException ex) {
			return false;
		}
	}

	/**
	 * The holiday's Gregorian dates in a Gregorian year: none, one, or (for several announced
	 * dates) more. The rule is valid (see {@link #requireValidRule}), so the only fixed dates that
	 * are skipped are 29 February in a common year and Pagume 6 outside an Ethiopian leap year.
	 * Ethiopian dates outside the range of {@link EthiopianDate} (years 1900 to 2199) do not occur
	 * either.
	 */
	public SortedSet<LocalDate> datesIn(int year) {
		SortedSet<LocalDate> dates = new TreeSet<>();
		switch (dateRule) {
			case GREGORIAN_FIXED -> {
				try {
					dates.add(LocalDate.of(year, Objects.requireNonNull(ruleMonth), Objects.requireNonNull(ruleDay)));
				}
				catch (DateTimeException ex) {
					// 29 February in a common year: no holiday that year.
				}
			}
			case ETHIOPIAN_FIXED -> {
				// A Gregorian year overlaps the end of Ethiopian year (year - 8) and the start of (year - 7).
				for (int ethiopianYear = year - 8; ethiopianYear <= year - 7; ethiopianYear++) {
					try {
						LocalDate date = EthiopianDate
							.of(ethiopianYear, Objects.requireNonNull(ruleMonth), Objects.requireNonNull(ruleDay))
							.toGregorian();
						if (date.getYear() == year) {
							dates.add(date);
						}
					}
					catch (DateTimeException ex) {
						// Pagume 6 in a common year, or outside the supported range: no holiday then.
					}
				}
			}
			case ANNOUNCED -> announcedDates.stream().filter(date -> date.getYear() == year).forEach(dates::add);
		}
		return dates;
	}

}

package com.homeservice.api.markets;

import java.time.DateTimeException;
import java.time.LocalDate;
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

	public PublicHolidayView {
		Objects.requireNonNull(dateRule, "dateRule");
		if ((dateRule == HolidayDateRule.ANNOUNCED) != (ruleMonth == null) || (ruleMonth == null) != (ruleDay == null)) {
			throw new IllegalArgumentException(code + ": a fixed rule has a month and day, an announced one has neither");
		}
		announcedDates = Set.copyOf(announcedDates);
		names = List.copyOf(names);
	}

	/**
	 * The holiday's Gregorian dates in a Gregorian year: none, one, or (for an Ethiopian date near
	 * the year's ends, or several announced dates) more. A fixed date that does not exist in a year
	 * (29 February, Pagume 6) does not occur that year. Ethiopian dates outside the range of
	 * {@link EthiopianDate} do not occur either.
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

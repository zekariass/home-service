package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

/**
 * Business-time arithmetic for SLAs (Design §8.3): weekends and public holidays do not count,
 * local times are in the market's IANA zone. The hours here are Monday to Friday 08:00 to 17:00,
 * like the illustrative seed.
 */
class BusinessCalendarTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final PublicHolidayView ENKUTATASH = new PublicHolidayView("ENKUTATASH", HolidayDateRule.ETHIOPIAN_FIXED, 1, 1,
			Set.of(), List.of());

	static final PublicHolidayView LABOUR_DAY = new PublicHolidayView("LABOUR_DAY", HolidayDateRule.GREGORIAN_FIXED, 5, 1,
			Set.of(), List.of());

	static final Predicate<LocalDate> NO_HOLIDAYS = date -> false;

	/**
	 * Plan P0.13: "2 business hours from Friday 16:00" across a weekend and an Ethiopian public
	 * holiday. Enkutatash (Meskerem 1, 2021 in the Ethiopian calendar) is Monday 11 September 2028,
	 * so the second hour runs on Tuesday.
	 */
	@Test
	void twoBusinessHoursFromFridayAfternoonSkipTheWeekendAndAnEthiopianHoliday() {
		BusinessCalendar calendar = weekdays(new HolidayDates(List.of(ENKUTATASH)));
		Instant friday = at(2028, 9, 8, 16, 0);

		assertThat(LocalDate.of(2028, 9, 11).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
		assertThat(calendar.isHoliday(LocalDate.of(2028, 9, 11))).isTrue();
		assertThat(calendar.plus(friday, Duration.ofHours(2))).isEqualTo(at(2028, 9, 12, 9, 0));
	}

	@Test
	void withoutTheHolidayTheSecondHourRunsOnMonday() {
		BusinessCalendar calendar = weekdays(NO_HOLIDAYS);

		assertThat(calendar.plus(at(2028, 9, 8, 16, 0), Duration.ofHours(2))).isEqualTo(at(2028, 9, 11, 9, 0));
	}

	@Test
	void aGregorianHolidayOnMondayIsSkippedToo() {
		BusinessCalendar calendar = weekdays(new HolidayDates(List.of(LABOUR_DAY)));

		assertThat(calendar.plus(at(2028, 4, 28, 16, 0), Duration.ofHours(2))).isEqualTo(at(2028, 5, 2, 9, 0));
	}

	@Test
	void timeWithinOneIntervalIsPlainAddition() {
		assertThat(weekdays(NO_HOLIDAYS).plus(at(2028, 9, 6, 9, 15), Duration.ofMinutes(30)))
			.isEqualTo(at(2028, 9, 6, 9, 45));
	}

	@Test
	void usingUpAnIntervalExactlyEndsAtItsClose() {
		assertThat(weekdays(NO_HOLIDAYS).plus(at(2028, 9, 8, 16, 0), Duration.ofHours(1))).isEqualTo(at(2028, 9, 8, 17, 0));
	}

	@Test
	void startingOutsideBusinessHoursCountsFromTheNextOpening() {
		BusinessCalendar calendar = weekdays(NO_HOLIDAYS);

		assertThat(calendar.plus(at(2028, 9, 9, 11, 0), Duration.ofMinutes(30))).isEqualTo(at(2028, 9, 11, 8, 30));
		assertThat(calendar.plus(at(2028, 9, 6, 6, 0), Duration.ofHours(1))).isEqualTo(at(2028, 9, 6, 9, 0));
		assertThat(calendar.plus(at(2028, 9, 6, 20, 0), Duration.ZERO)).isEqualTo(at(2028, 9, 7, 8, 0));
	}

	@Test
	void longDurationsSpanSeveralDays() {
		// 20 business hours from Wednesday 08:00: 9 Wednesday, 9 Thursday, 2 on Friday.
		assertThat(weekdays(NO_HOLIDAYS).plus(at(2028, 9, 6, 8, 0), Duration.ofHours(20))).isEqualTo(at(2028, 9, 8, 10, 0));
	}

	@Test
	void aLunchBreakDoesNotCount() {
		List<BusinessHoursInterval> hours = new ArrayList<>();
		for (DayOfWeek day : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY)) {
			hours.add(new BusinessHoursInterval(day, LocalTime.of(8, 30), LocalTime.of(12, 30), true));
			hours.add(new BusinessHoursInterval(day, LocalTime.of(13, 30), LocalTime.of(17, 30), true));
		}
		BusinessCalendar calendar = new BusinessCalendar(ADDIS_ABABA, hours, NO_HOLIDAYS);

		assertThat(calendar.plus(at(2028, 9, 6, 12, 0), Duration.ofHours(1))).isEqualTo(at(2028, 9, 6, 14, 0));
		assertThat(calendar.isOpen(at(2028, 9, 6, 13, 0))).isFalse();
		assertThat(calendar.between(at(2028, 9, 6, 12, 0), at(2028, 9, 6, 14, 0))).isEqualTo(Duration.ofHours(1));
	}

	@Test
	void overlappingIntervalsAreMergedNotCountedTwice() {
		List<BusinessHoursInterval> hours = List.of(
				new BusinessHoursInterval(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(12, 0), true),
				new BusinessHoursInterval(DayOfWeek.MONDAY, LocalTime.of(10, 0), LocalTime.of(14, 0), true));
		BusinessCalendar calendar = new BusinessCalendar(ADDIS_ABABA, hours, NO_HOLIDAYS);

		assertThat(calendar.between(at(2028, 9, 11, 0, 0), at(2028, 9, 12, 0, 0))).isEqualTo(Duration.ofHours(6));
	}

	@Test
	void elapsedBusinessTimeSkipsTheWeekendAndTheHoliday() {
		BusinessCalendar calendar = weekdays(new HolidayDates(List.of(ENKUTATASH)));

		assertThat(calendar.between(at(2028, 9, 8, 16, 0), at(2028, 9, 12, 9, 0))).isEqualTo(Duration.ofHours(2));
		assertThat(calendar.between(at(2028, 9, 9, 10, 0), at(2028, 9, 11, 16, 0))).isEqualTo(Duration.ZERO);
	}

	@Test
	void isOpenOnlyDuringBusinessHoursOnBusinessDays() {
		BusinessCalendar calendar = weekdays(new HolidayDates(List.of(ENKUTATASH)));

		assertThat(calendar.isOpen(at(2028, 9, 8, 8, 0))).isTrue();
		assertThat(calendar.isOpen(at(2028, 9, 8, 17, 0))).isFalse();
		assertThat(calendar.isOpen(at(2028, 9, 9, 10, 0))).isFalse();
		assertThat(calendar.isOpen(at(2028, 9, 11, 10, 0))).isFalse();
		assertThat(calendar.isOpen(at(2028, 9, 12, 10, 0))).isTrue();
	}

	/** Business hours are local: 08:00 in Addis Ababa is 05:00 UTC. */
	@Test
	void businessHoursAreInTheMarketsTimeZone() {
		BusinessCalendar calendar = weekdays(NO_HOLIDAYS);

		assertThat(calendar.isOpen(Instant.parse("2028-09-06T05:00:00Z"))).isTrue();
		assertThat(calendar.isOpen(Instant.parse("2028-09-06T04:59:59Z"))).isFalse();
		assertThat(calendar.isOpen(Instant.parse("2028-09-06T14:00:00Z"))).isFalse();
	}

	/** A zone with daylight saving: the clocks go forward on 2028-03-12 in New York. */
	@Test
	void localHoursFollowTheZonesDaylightSavingRules() {
		ZoneId newYork = ZoneId.of("America/New_York");
		BusinessCalendar calendar = new BusinessCalendar(newYork, nineToFive(), NO_HOLIDAYS);

		Instant fridayAfternoon = LocalDateTime.of(2028, 3, 10, 16, 0).atZone(newYork).toInstant();
		Instant deadline = calendar.plus(fridayAfternoon, Duration.ofHours(2));

		// One hour on Friday, one on Monday; 66 hours on the wall clock, but only 65 really pass.
		assertThat(deadline).isEqualTo(LocalDateTime.of(2028, 3, 13, 10, 0).atZone(newYork).toInstant());
		assertThat(Duration.between(fridayAfternoon, deadline)).isEqualTo(Duration.ofHours(65));
	}

	@Test
	void aNegativeAmountIsRejected() {
		assertThatThrownBy(() -> weekdays(NO_HOLIDAYS).plus(at(2028, 9, 6, 9, 0), Duration.ofMinutes(-1)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	/** A timer that has not started yet has run for no time, rather than failing. */
	@Test
	void noBusinessTimeRunsBackwards() {
		BusinessCalendar calendar = weekdays(NO_HOLIDAYS);

		assertThat(calendar.between(at(2028, 9, 6, 10, 0), at(2028, 9, 6, 9, 0))).isEqualTo(Duration.ZERO);
		assertThat(calendar.between(at(2028, 9, 6, 10, 0), at(2028, 9, 6, 10, 0))).isEqualTo(Duration.ZERO);
	}

	/** Uganda has no business hours yet: a deadline there is a configuration gap, said plainly. */
	@Test
	void aMarketWithoutBusinessHoursHasNoDeadlines() {
		BusinessCalendar noHours = new BusinessCalendar(ZoneId.of("Africa/Kampala"), List.of(), NO_HOLIDAYS);

		assertThatThrownBy(() -> noHours.plus(at(2028, 9, 6, 9, 0), Duration.ofHours(1)))
			.isInstanceOf(BusinessHoursNotConfiguredException.class)
			.hasMessageContaining("no business hours");
		assertThat(noHours.between(at(2028, 9, 4, 0, 0), at(2028, 9, 11, 0, 0))).isEqualTo(Duration.ZERO);
		assertThatThrownBy(() -> new BusinessCalendar(ADDIS_ABABA, nineToFive(), date -> true).plus(at(2028, 9, 6, 9, 0),
				Duration.ofHours(1))).isInstanceOf(BusinessHoursNotConfiguredException.class);
	}

	static BusinessCalendar weekdays(Predicate<LocalDate> holidays) {
		List<BusinessHoursInterval> hours = new ArrayList<>();
		for (DayOfWeek day : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY)) {
			hours.add(new BusinessHoursInterval(day, LocalTime.of(8, 0), LocalTime.of(17, 0), true));
		}
		return new BusinessCalendar(ADDIS_ABABA, hours, holidays);
	}

	static List<BusinessHoursInterval> nineToFive() {
		List<BusinessHoursInterval> hours = new ArrayList<>();
		for (DayOfWeek day : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY)) {
			hours.add(new BusinessHoursInterval(day, LocalTime.of(9, 0), LocalTime.of(17, 0), false));
		}
		return hours;
	}

	static Instant at(int year, int month, int day, int hour, int minute) {
		return LocalDateTime.of(year, month, day, hour, minute).atZone(ADDIS_ABABA).toInstant();
	}

}

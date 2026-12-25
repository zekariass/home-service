package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.provider.AvailabilityCalendarView.Day;
import com.homeservice.api.provider.AvailabilityCalendarView.DaySource;
import com.homeservice.api.provider.AvailabilityExpansion.ExceptionDay;
import com.homeservice.api.provider.AvailabilityExpansion.Inputs;
import com.homeservice.api.provider.AvailabilityExpansion.LeaveSpan;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;

/**
 * The availability expansion on its own: wall-clock slots in a zone to instants, across DST gaps
 * and overlaps, and the precedence of leave, days off, changed hours and the weekly pattern.
 */
class AvailabilityExpansionTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final ZoneId LONDON = ZoneId.of("Europe/London");

	static final UUID PROVIDER = UUID.fromString("01a2b4f0-0000-7000-8000-00000000a001");

	static TimeSlot slot(String start, String end) {
		return new TimeSlot(LocalTime.parse(start), LocalTime.parse(end));
	}

	static AvailabilityWindow window(String start, String end) {
		return new AvailabilityWindow(Instant.parse(start), Instant.parse(end));
	}

	// Time zones

	@Test
	void aZoneWithoutTransitionsMapsEachSlotToOneWindow() {
		// Monday 11 January 2027; Addis Ababa is UTC+3 all year.
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-01-11"),
				List.of(slot("08:00", "12:00"), slot("14:00", "17:30")), ADDIS_ABABA))
			.containsExactly(window("2027-01-11T05:00:00Z", "2027-01-11T09:00:00Z"),
					window("2027-01-11T11:00:00Z", "2027-01-11T14:30:00Z"));
	}

	@Test
	void aGapRemovesTheLocalTimesThatDoNotExist() {
		// Sunday 28 March 2027: London's clocks go from 01:00 GMT to 02:00 BST.
		List<AvailabilityWindow> windows = AvailabilityExpansion.windows(LocalDate.parse("2027-03-28"),
				List.of(slot("00:30", "03:00")), LONDON);

		assertThat(windows).containsExactly(window("2027-03-28T00:30:00Z", "2027-03-28T02:00:00Z"));
		assertThat(AvailabilityExpansion.length(windows)).isEqualTo(Duration.ofMinutes(90));
	}

	@Test
	void aSlotEntirelyInsideAGapIsNoTimeAtAll() {
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-03-28"), List.of(slot("01:15", "01:45")),
				LONDON))
			.isEmpty();
	}

	@Test
	void anOverlapKeepsBothOccurrencesOfTheRepeatedHour() {
		// Sunday 31 October 2027: London's clocks go back from 02:00 BST to 01:00 GMT.
		List<AvailabilityWindow> windows = AvailabilityExpansion.windows(LocalDate.parse("2027-10-31"),
				List.of(slot("00:00", "03:00")), LONDON);

		assertThat(windows).containsExactly(window("2027-10-30T23:00:00Z", "2027-10-31T03:00:00Z"));
		assertThat(AvailabilityExpansion.length(windows)).isEqualTo(Duration.ofHours(4));
	}

	@Test
	void aSlotInsideTheRepeatedHourIsTwoWindowsAnHourApart() {
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-10-31"), List.of(slot("01:15", "01:45")),
				LONDON))
			.containsExactly(window("2027-10-31T00:15:00Z", "2027-10-31T00:45:00Z"),
					window("2027-10-31T01:15:00Z", "2027-10-31T01:45:00Z"));
	}

	@Test
	void aDayWhoseMidnightDoesNotExistStartsAtItsFirstValidTime() {
		// 4 November 2018: São Paulo's clocks went from 00:00 to 01:00 (UTC-3 to UTC-2).
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2018-11-04"), List.of(slot("00:00", "02:00")),
				ZoneId.of("America/Sao_Paulo")))
			.containsExactly(window("2018-11-04T03:00:00Z", "2018-11-04T04:00:00Z"));
	}

	@Test
	void ordinaryDaysEitherSideOfATransitionUseTheirOwnOffset() {
		List<TimeSlot> nineToFive = List.of(slot("09:00", "17:00"));
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-03-27"), nineToFive, LONDON))
			.containsExactly(window("2027-03-27T09:00:00Z", "2027-03-27T17:00:00Z"));
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-03-29"), nineToFive, LONDON))
			.containsExactly(window("2027-03-29T08:00:00Z", "2027-03-29T16:00:00Z"));
	}

	@Test
	void touchingSlotsAreMergedIntoOneWindow() {
		assertThat(AvailabilityExpansion.windows(LocalDate.parse("2027-01-11"),
				List.of(slot("12:00", "15:00"), slot("08:00", "12:00")), ADDIS_ABABA))
			.containsExactly(window("2027-01-11T05:00:00Z", "2027-01-11T12:00:00Z"));
	}

	// Precedence

	static Inputs inputs(Map<LocalDate, ExceptionDay> exceptions, List<LeaveSpan> leave) {
		return new Inputs(ADDIS_ABABA, Map.of(DayOfWeek.MONDAY, List.of(slot("08:00", "12:00")), DayOfWeek.TUESDAY,
				List.of(slot("08:00", "12:00"))), exceptions, leave);
	}

	@Test
	void leaveWinsOverEverythingThenADayOffThenChangedHoursThenThePattern() {
		LocalDate monday = LocalDate.parse("2027-01-11");
		LocalDate tuesday = monday.plusDays(1);
		LocalDate nextMonday = monday.plusDays(7);
		LocalDate nextTuesday = monday.plusDays(8);
		Inputs inputs = inputs(Map.of(monday, new ExceptionDay(ExceptionKind.CHANGED_HOURS, List.of(slot("13:00", "15:00"))),
				tuesday, new ExceptionDay(ExceptionKind.DAY_OFF, List.of()), nextMonday,
				new ExceptionDay(ExceptionKind.CHANGED_HOURS, List.of(slot("13:00", "15:00")))),
				List.of(new LeaveSpan(nextMonday, nextMonday)));

		List<Day> days = AvailabilityExpansion.days(monday, nextTuesday, inputs);

		assertThat(days).hasSize(9);
		assertThat(days.get(0)).isEqualTo(new Day(monday, DaySource.CHANGED_HOURS,
				List.of(window("2027-01-11T10:00:00Z", "2027-01-11T12:00:00Z"))));
		assertThat(days.get(1)).isEqualTo(new Day(tuesday, DaySource.DAY_OFF, List.of()));
		assertThat(days.get(2)).isEqualTo(new Day(monday.plusDays(2), DaySource.WEEKLY_PATTERN, List.of()));
		assertThat(days.get(7)).isEqualTo(new Day(nextMonday, DaySource.LEAVE, List.of()));
		assertThat(days.get(8)).isEqualTo(new Day(nextTuesday, DaySource.WEEKLY_PATTERN,
				List.of(window("2027-01-19T05:00:00Z", "2027-01-19T09:00:00Z"))));
	}

	// Matching a window

	@Test
	void aWindowInsideASlotIsCoveredAndClipped() {
		ProviderAvailabilityMatch match = AvailabilityExpansion.match(PROVIDER, Instant.parse("2027-01-11T06:00:00Z"),
				Instant.parse("2027-01-11T08:00:00Z"), inputs(Map.of(), List.of()));

		assertThat(match.coversWindow()).isTrue();
		assertThat(match.onLeave()).isFalse();
		assertThat(match.windows()).containsExactly(window("2027-01-11T06:00:00Z", "2027-01-11T08:00:00Z"));
	}

	@Test
	void aWindowReachingPastTheSlotIsNotCoveredButShowsWhatIsAvailable() {
		ProviderAvailabilityMatch match = AvailabilityExpansion.match(PROVIDER, Instant.parse("2027-01-11T08:00:00Z"),
				Instant.parse("2027-01-11T10:00:00Z"), inputs(Map.of(), List.of()));

		assertThat(match.coversWindow()).isFalse();
		assertThat(match.windows()).containsExactly(window("2027-01-11T08:00:00Z", "2027-01-11T09:00:00Z"));
	}

	@Test
	void aWindowOverTwoDaysSeesBothDaysInTheProvidersZone() {
		// Monday 21:00 UTC to Tuesday 06:00 UTC is Tuesday 00:00 to 09:00 in Addis Ababa.
		ProviderAvailabilityMatch match = AvailabilityExpansion.match(PROVIDER, Instant.parse("2027-01-11T20:00:00Z"),
				Instant.parse("2027-01-12T06:00:00Z"), inputs(Map.of(), List.of()));

		assertThat(match.windows()).containsExactly(window("2027-01-12T05:00:00Z", "2027-01-12T06:00:00Z"));
	}

	@Test
	void leaveOnAnyDayTheWindowTouchesIsReported() {
		LocalDate tuesday = LocalDate.parse("2027-01-12");
		ProviderAvailabilityMatch match = AvailabilityExpansion.match(PROVIDER, Instant.parse("2027-01-11T06:00:00Z"),
				Instant.parse("2027-01-12T06:00:00Z"), inputs(Map.of(), List.of(new LeaveSpan(tuesday, tuesday))));

		assertThat(match.onLeave()).isTrue();
		assertThat(match.coversWindow()).isFalse();
		assertThat(match.windows()).containsExactly(window("2027-01-11T06:00:00Z", "2027-01-11T09:00:00Z"));
	}

}

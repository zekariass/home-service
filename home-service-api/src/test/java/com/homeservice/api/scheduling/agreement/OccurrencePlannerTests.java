package com.homeservice.api.scheduling.agreement;

import static java.time.DayOfWeek.FRIDAY;
import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.SUNDAY;
import static java.time.DayOfWeek.THURSDAY;
import static java.time.DayOfWeek.TUESDAY;
import static java.time.DayOfWeek.WEDNESDAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.homeservice.api.scheduling.agreement.OccurrencePlanner.Pause;
import com.homeservice.api.scheduling.agreement.OccurrencePlanner.Planned;
import com.homeservice.api.scheduling.agreement.OccurrencePlanner.Span;
import com.homeservice.api.shared.id.UuidV7;

/**
 * The planner on its own: slots, windows, schedule versions, holidays, pauses and time zones,
 * including a zone with daylight saving (Ethiopia has none, but the code is generic).
 */
class OccurrencePlannerTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

	/** Enkutatash (Meskerem 1) and Meskel (Meskerem 17) in 2028: Monday 11 and Wednesday 27 September. */
	static final Set<LocalDate> ETHIOPIAN_HOLIDAYS_2028 = Set.of(LocalDate.of(2028, 9, 11), LocalDate.of(2028, 9, 27));

	static final Predicate<LocalDate> NO_HOLIDAYS = date -> false;

	/** The illustrative holiday move reach of application.yaml. */
	static final int MOVE_DAYS = 6;

	static final ZoneId KAMPALA = ZoneId.of("Africa/Kampala");

	static final UUID SCHEDULE = UuidV7.next();

	/** Monday 4 September 2028 to Sunday 1 October 2028: four weeks across both holidays. */
	static final ScheduleRule.Weekly FOUR_WEEKS_MON_WED_FRI = new ScheduleRule.Weekly(LocalDate.of(2028, 9, 4),
			LocalDate.of(2028, 10, 1), EnumSet.of(MONDAY, WEDNESDAY, FRIDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);

	/** Midnight in Addis Ababa on the plan's first day, and four weeks later. */
	static final Instant FROM = Instant.parse("2028-09-03T21:00:00Z");

	static final Instant UNTIL = Instant.parse("2028-10-01T21:00:00Z");

	// --- Holidays: the done-when case without the database ---

	@Test
	void keepingHolidaysGivesAllTwelveVisitsAndMarksTheTwoHolidays() {
		List<Planned> planned = plan(FOUR_WEEKS_MON_WED_FRI, HolidayRule.KEEP);

		assertThat(planned).hasSize(12);
		assertThat(planned).filteredOn(Planned::onPublicHoliday)
			.extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(LocalDate.of(2028, 9, 11), LocalDate.of(2028, 9, 27));
		assertThat(planned.getFirst().startsAt()).isEqualTo(Instant.parse("2028-09-04T06:00:00Z"));
		assertThat(planned.getFirst().endsAt()).isEqualTo(Instant.parse("2028-09-04T10:00:00Z"));
	}

	@Test
	void skippingHolidaysLeavesOutEnkutatashAndMeskel() {
		List<Planned> planned = plan(FOUR_WEEKS_MON_WED_FRI, HolidayRule.SKIP);

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 4), date(9, 6), date(9, 8), date(9, 13), date(9, 15), date(9, 18), date(9, 20),
					date(9, 22), date(9, 25), date(9, 29));
		assertThat(planned).noneMatch(Planned::onPublicHoliday);
	}

	@Test
	void movingHolidaysTakesTheNextDayWithoutAVisitAndKeepsTheSlot() {
		List<Planned> planned = plan(FOUR_WEEKS_MON_WED_FRI, HolidayRule.MOVE_TO_NEXT_FREE_DAY);

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 4), date(9, 6), date(9, 8), date(9, 12), date(9, 13), date(9, 15), date(9, 18),
					date(9, 20), date(9, 22), date(9, 25), date(9, 28), date(9, 29));
		Planned movedEnkutatash = planned.get(3);
		assertThat(movedEnkutatash.slot()).isEqualTo(LocalDateTime.of(2028, 9, 11, 9, 0));
		assertThat(movedEnkutatash.startsAt()).isEqualTo(Instant.parse("2028-09-12T06:00:00Z"));
		assertThat(movedEnkutatash.onPublicHoliday()).isFalse();
	}

	@Test
	void aMoveSkipsDaysThatAreHolidaysOrAlreadyHaveAVisit() {
		// Holidays on Monday and Tuesday: Monday's visit cannot go to Tuesday (a holiday) or
		// Wednesday (a visit day), so it goes to Thursday.
		Predicate<LocalDate> holidays = Set.of(date(9, 11), date(9, 12))::contains;

		List<Planned> planned = planned(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA, FROM, UNTIL,
				holidays, HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of());

		assertThat(planned).filteredOn(occurrence -> occurrence.slot().toLocalDate().equals(date(9, 11)))
			.singleElement()
			.satisfies(moved -> assertThat(localDate(moved, ADDIS_ABABA)).isEqualTo(date(9, 14)));
	}

	@Test
	void aMoveWithNoFreeDayInTheNextSixDaysSkipsTheSlot() {
		ScheduleRule.Weekly everyDay = new ScheduleRule.Weekly(date(9, 4), date(9, 30), EnumSet.allOf(DayOfWeek.class),
				LocalTime.of(9, 0), Duration.ofHours(2), 1);

		List<Planned> planned = planned(List.of(span(everyDay)), ADDIS_ABABA, FROM, UNTIL,
				ETHIOPIAN_HOLIDAYS_2028::contains, HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of());

		assertThat(planned).extracting(Planned::slot)
			.extracting(LocalDateTime::toLocalDate)
			.doesNotContain(date(9, 11), date(9, 27));
		assertThat(planned).hasSize(27 - 2);
	}

	@Test
	void aMoveNeverGoesPastTheScheduleEnd() {
		// The last visit, Friday 29 September, is on a holiday; Saturday 30 is free but after the end.
		ScheduleRule.Weekly endingFriday = new ScheduleRule.Weekly(date(9, 4), date(9, 29),
				EnumSet.of(MONDAY, WEDNESDAY, FRIDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);

		List<Planned> planned = planned(List.of(span(endingFriday)), ADDIS_ABABA, FROM, UNTIL,
				Set.of(date(9, 29))::contains, HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of());

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA)).doesNotContain(date(9, 29),
				date(9, 30));
	}

	// --- Slots, windows and versions ---

	@Test
	void onlySlotsStartingInTheWindowArePlanned() {
		Instant from = Instant.parse("2028-09-06T06:00:00Z");
		Instant until = Instant.parse("2028-09-13T06:00:00Z");

		List<Planned> planned = planned(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA, from, until,
				NO_HOLIDAYS, HolidayRule.KEEP, List.of());

		// Wednesday 6 starts exactly at `from` (included); Wednesday 13 exactly at `until` (excluded).
		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 6), date(9, 8), date(9, 11));
	}

	@Test
	void eachScheduleVersionPlansOnlyTheSlotsInItsOwnPeriod() {
		Instant switchover = Instant.parse("2028-09-15T00:00:00Z");
		ScheduleRule.Weekly tuesdaysAndThursdays = new ScheduleRule.Weekly(date(9, 4), date(10, 1),
				EnumSet.of(TUESDAY, THURSDAY), LocalTime.of(10, 0), Duration.ofHours(3), 1);
		UUID second = UuidV7.next();

		List<Planned> planned = planned(
				List.of(new Span(SCHEDULE, FOUR_WEEKS_MON_WED_FRI, FROM, switchover),
						new Span(second, tuesdaysAndThursdays, switchover, null)),
				ADDIS_ABABA, FROM, Instant.parse("2028-09-22T00:00:00Z"), NO_HOLIDAYS, HolidayRule.KEEP, List.of());

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 4), date(9, 6), date(9, 8), date(9, 11), date(9, 13), date(9, 19), date(9, 21));
		assertThat(planned.subList(5, 7)).allMatch(occurrence -> occurrence.scheduleId().equals(second));
		assertThat(planned.get(5).endsAt()).isEqualTo(Instant.parse("2028-09-19T10:00:00Z"));
	}

	@Test
	void anIntervalOfTwoWeeksPlansEveryOtherWeekCountedFromTheFirstWeek() {
		// Starts on a Wednesday: its week (from Monday 4) has slots, the next one not.
		ScheduleRule.Weekly fortnightly = new ScheduleRule.Weekly(date(9, 6), null, EnumSet.of(MONDAY, FRIDAY),
				LocalTime.of(9, 0), Duration.ofHours(4), 2);

		List<Planned> planned = plan(fortnightly, HolidayRule.KEEP);

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 8), date(9, 18), date(9, 22));
	}

	@Test
	void pausedDatesHaveNoOccurrences() {
		List<Planned> planned = planned(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA, FROM, UNTIL,
				NO_HOLIDAYS, HolidayRule.KEEP, List.of(new Pause(date(9, 13), date(9, 20))));

		assertThat(planned).extracting(occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(date(9, 4), date(9, 6), date(9, 8), date(9, 11), date(9, 22), date(9, 25), date(9, 27),
					date(9, 29));
	}

	@Test
	void aOneTimeVisitIsPlannedBeyondTheHorizonAndKeptOnAHoliday() {
		ScheduleRule.OneTime enkutatash = new ScheduleRule.OneTime(date(9, 11), LocalTime.of(9, 0), Duration.ofHours(4));

		List<Planned> planned = planned(List.of(span(enkutatash)), ADDIS_ABABA, FROM,
				FROM.plus(Duration.ofDays(1)), ETHIOPIAN_HOLIDAYS_2028::contains, HolidayRule.SKIP, List.of());

		assertThat(planned).singleElement().satisfies(visit -> {
			assertThat(visit.startsAt()).isEqualTo(Instant.parse("2028-09-11T06:00:00Z"));
			assertThat(visit.onPublicHoliday()).isTrue();
		});
	}

	// --- Moves never put two visits on one day (review M1) ---

	@Test
	void consecutiveHolidaysOnConsecutiveVisitDaysMoveToDifferentDays() {
		// Thursday and Friday visits in Kampala; Christmas (Thu 25) and Boxing Day (Fri 26) 2025.
		ScheduleRule.Weekly thursdaysAndFridays = new ScheduleRule.Weekly(LocalDate.of(2025, 12, 1), null,
				EnumSet.of(THURSDAY, FRIDAY), LocalTime.of(9, 0), Duration.ofHours(3), 1);
		Predicate<LocalDate> holidays = Set.of(LocalDate.of(2025, 12, 25), LocalDate.of(2025, 12, 26))::contains;

		List<Planned> planned = planned(List.of(span(thursdaysAndFridays)), KAMPALA,
				Instant.parse("2025-12-21T21:00:00Z"), Instant.parse("2025-12-28T21:00:00Z"), holidays,
				HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of());

		assertThat(planned).extracting(Planned::slot, occurrence -> localDate(occurrence, KAMPALA))
			.containsExactly(tuple(LocalDateTime.of(2025, 12, 25, 9, 0), LocalDate.of(2025, 12, 27)),
					tuple(LocalDateTime.of(2025, 12, 26, 9, 0), LocalDate.of(2025, 12, 28)));
	}

	@Test
	void aMoveNeverLandsOnASlotOfTheNextScheduleVersion() {
		// Version 1 has Mondays until Tuesday 12 September 00:00; version 2 has Tuesdays from then.
		Instant handover = Instant.parse("2028-09-11T21:00:00Z");
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(date(9, 4), null, EnumSet.of(MONDAY), LocalTime.of(9, 0),
				Duration.ofHours(4), 1);
		ScheduleRule.Weekly tuesdays = new ScheduleRule.Weekly(date(9, 4), null, EnumSet.of(TUESDAY), LocalTime.of(9, 0),
				Duration.ofHours(4), 1);
		UUID version2 = UuidV7.next();

		List<Planned> planned = planned(
				List.of(new Span(SCHEDULE, mondays, Instant.MIN, handover), new Span(version2, tuesdays, handover, null)),
				ADDIS_ABABA, FROM, Instant.parse("2028-09-14T21:00:00Z"), ETHIOPIAN_HOLIDAYS_2028::contains,
				HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of());

		assertThat(planned).extracting(Planned::scheduleId, occurrence -> localDate(occurrence, ADDIS_ABABA))
			.containsExactly(tuple(SCHEDULE, date(9, 4)), tuple(version2, date(9, 12)), tuple(SCHEDULE, date(9, 13)));
	}

	@Test
	void aMoveAvoidsADayHeldByAnOccurrenceThatStaysWhereItIs() {
		// A locked or rescheduled visit holds Tuesday 12 September, so Enkutatash's visit goes to Thursday.
		LocalDate held = date(9, 12);

		OccurrencePlanner.Plan plan = checked(OccurrencePlanner.plan(List.of(span(FOUR_WEEKS_MON_WED_FRI)),
				ADDIS_ABABA, FROM, UNTIL, ETHIOPIAN_HOLIDAYS_2028::contains, HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of(),
				MOVE_DAYS, (date, slot) -> date.equals(held)));

		assertThat(plan.planned()).filteredOn(occurrence -> occurrence.slot().toLocalDate().equals(date(9, 11)))
			.singleElement()
			.satisfies(occurrence -> assertThat(localDate(occurrence, ADDIS_ABABA)).isEqualTo(date(9, 14)));
	}

	@Test
	void aHolidaySlotWithNoFreeDayInReachIsDroppedAndReported() {
		ScheduleRule.Weekly everyDay = new ScheduleRule.Weekly(date(9, 4), null, EnumSet.allOf(DayOfWeek.class),
				LocalTime.of(8, 0), Duration.ofHours(9), 1);

		OccurrencePlanner.Plan plan = checked(OccurrencePlanner.plan(List.of(span(everyDay)), ADDIS_ABABA, FROM,
				Instant.parse("2028-09-14T21:00:00Z"), ETHIOPIAN_HOLIDAYS_2028::contains,
				HolidayRule.MOVE_TO_NEXT_FREE_DAY, List.of(), MOVE_DAYS, OccurrencePlanner.NOTHING_TAKEN));

		assertThat(plan.dropped()).containsExactly(LocalDateTime.of(2028, 9, 11, 8, 0));
		assertThat(plan.planned()).hasSize(10);
	}

	@Test
	void knowsWhetherTheLatestVersionHasSlotsAfterAnInstant() {
		Instant lastSlot = Instant.parse("2028-09-29T06:00:00Z");

		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA, lastSlot, HolidayRule.KEEP, MOVE_DAYS)).isTrue();
		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA,
				lastSlot.plusSeconds(1), HolidayRule.KEEP, MOVE_DAYS)).isFalse();
		// A visit moved off a holiday can land up to six days after the last slot.
		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA,
				lastSlot.plus(Duration.ofDays(6)), HolidayRule.MOVE_TO_NEXT_FREE_DAY, MOVE_DAYS)).isTrue();
		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(FOUR_WEEKS_MON_WED_FRI)), ADDIS_ABABA,
				lastSlot.plus(Duration.ofDays(6)).plusSeconds(1), HolidayRule.MOVE_TO_NEXT_FREE_DAY, MOVE_DAYS)).isFalse();
		ScheduleRule.Weekly openEnded = new ScheduleRule.Weekly(date(9, 4), null, EnumSet.of(MONDAY),
				LocalTime.of(9, 0), Duration.ofHours(1), 1);
		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(openEnded)), ADDIS_ABABA, Instant.MAX, HolidayRule.KEEP, MOVE_DAYS)).isTrue();
		ScheduleRule.OneTime once = new ScheduleRule.OneTime(date(9, 4), LocalTime.of(9, 0), Duration.ofHours(1));
		assertThat(OccurrencePlanner.hasSlotsAfter(List.of(span(once)), ADDIS_ABABA, FROM, HolidayRule.KEEP, MOVE_DAYS)).isFalse();
	}

	// --- Time zones with daylight saving ---

	@Test
	void aWeeklyStartKeepsItsLocalTimeAcrossADaylightSavingChange() {
		// Europe/Berlin moves from UTC+1 to UTC+2 on Sunday 28 March 2027.
		ScheduleRule.Weekly saturdays = new ScheduleRule.Weekly(LocalDate.of(2027, 3, 20), null, EnumSet.of(SATURDAY),
				LocalTime.of(9, 0), Duration.ofHours(4), 1);

		List<Planned> planned = planned(List.of(span(saturdays)), BERLIN,
				Instant.parse("2027-03-19T00:00:00Z"), Instant.parse("2027-04-04T00:00:00Z"), NO_HOLIDAYS,
				HolidayRule.KEEP, List.of());

		assertThat(planned).extracting(Planned::startsAt)
			.containsExactly(Instant.parse("2027-03-20T08:00:00Z"), Instant.parse("2027-03-27T08:00:00Z"),
					Instant.parse("2027-04-03T07:00:00Z"));
		assertThat(planned).allSatisfy(
				occurrence -> assertThat(occurrence.startsAt().atZone(BERLIN).toLocalTime()).isEqualTo(LocalTime.of(9, 0)));
	}

	@Test
	void aStartInTheSpringGapMovesForwardAndLastsItsElapsedDuration() {
		// 02:30 does not exist in Berlin on 28 March 2027; it becomes 03:30 (UTC+2), 01:30Z.
		ScheduleRule.Weekly sundays = new ScheduleRule.Weekly(LocalDate.of(2027, 3, 28), LocalDate.of(2027, 3, 28),
				EnumSet.of(SUNDAY), LocalTime.of(2, 30), Duration.ofHours(4), 1);

		List<Planned> planned = planned(List.of(span(sundays)), BERLIN,
				Instant.parse("2027-03-27T00:00:00Z"), Instant.parse("2027-03-29T00:00:00Z"), NO_HOLIDAYS,
				HolidayRule.KEEP, List.of());

		assertThat(planned).singleElement().satisfies(occurrence -> {
			assertThat(occurrence.slot()).isEqualTo(LocalDateTime.of(2027, 3, 28, 2, 30));
			assertThat(occurrence.startsAt()).isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
			assertThat(occurrence.endsAt()).isEqualTo(Instant.parse("2027-03-28T05:30:00Z"));
		});
	}

	@Test
	void aStartInTheAutumnOverlapTakesTheEarlierOffset() {
		// 02:30 happens twice in Berlin on 31 October 2027; the first time is UTC+2, 00:30Z.
		ScheduleRule.Weekly sundays = new ScheduleRule.Weekly(LocalDate.of(2027, 10, 31), LocalDate.of(2027, 10, 31),
				EnumSet.of(SUNDAY), LocalTime.of(2, 30), Duration.ofHours(1), 1);

		List<Planned> planned = planned(List.of(span(sundays)), BERLIN,
				Instant.parse("2027-10-30T00:00:00Z"), Instant.parse("2027-11-01T00:00:00Z"), NO_HOLIDAYS,
				HolidayRule.KEEP, List.of());

		assertThat(planned).singleElement()
			.satisfies(occurrence -> assertThat(occurrence.startsAt()).isEqualTo(Instant.parse("2027-10-31T00:30:00Z")));
	}

	/** The planner with the illustrative reach and nothing taken; never two visits at one instant. */
	private static List<Planned> planned(List<Span> spans, ZoneId zone, Instant from, Instant until,
			Predicate<LocalDate> isHoliday, HolidayRule holidayRule, List<Pause> pauses) {
		return checked(OccurrencePlanner.plan(spans, zone, from, until, isHoliday, holidayRule, pauses, MOVE_DAYS,
				OccurrencePlanner.NOTHING_TAKEN)).planned();
	}

	private static OccurrencePlanner.Plan checked(OccurrencePlanner.Plan plan) {
		assertThat(plan.planned()).extracting(Planned::startsAt).doesNotHaveDuplicates();
		return plan;
	}

	private static List<Planned> plan(ScheduleRule rule, HolidayRule holidayRule) {
		return planned(List.of(span(rule)), ADDIS_ABABA, FROM, UNTIL, ETHIOPIAN_HOLIDAYS_2028::contains,
				holidayRule, List.of());
	}

	private static Span span(ScheduleRule rule) {
		return new Span(SCHEDULE, rule, Instant.MIN, null);
	}

	private static LocalDate localDate(Planned occurrence, ZoneId zone) {
		return occurrence.startsAt().atZone(zone).toLocalDate();
	}

	private static LocalDate date(int month, int day) {
		return LocalDate.of(2028, month, day);
	}

}

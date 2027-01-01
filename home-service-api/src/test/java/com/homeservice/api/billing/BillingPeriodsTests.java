package com.homeservice.api.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.homeservice.api.scheduling.agreement.ScheduleRule;

/** The arithmetic of billing schedules, without a database. */
class BillingPeriodsTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** Monday 4 September 2028. */
	static final LocalDate MONDAY = LocalDate.of(2028, 9, 4);

	static final ScheduleRule.Weekly FOUR_WEEKS_MWF = new ScheduleRule.Weekly(MONDAY, MONDAY.plusWeeks(4).minusDays(1),
			EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), LocalTime.of(9, 0), Duration.ofHours(4),
			1);

	@Test
	void cyclesFollowEachOtherFromTheAnchor() {
		BillingPeriods.Period first = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 28, 0);
		BillingPeriods.Period second = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 28, 1);
		assertThat(first.startsOn()).isEqualTo(MONDAY);
		assertThat(first.endsOn()).isEqualTo(MONDAY.plusDays(28)).isEqualTo(second.startsOn());
		assertThat(second.endsOn()).isEqualTo(MONDAY.plusDays(56));
	}

	@Test
	void monthsAreCalendarMonthsFromTheAnchorEvenAtTheEndOfAMonth() {
		LocalDate thirtyFirst = LocalDate.of(2029, 1, 31);
		BillingPeriods.Period january = BillingPeriods.period(BillingCadence.MONTH, thirtyFirst, null, 0);
		BillingPeriods.Period february = BillingPeriods.period(BillingCadence.MONTH, thirtyFirst, null, 1);
		BillingPeriods.Period march = BillingPeriods.period(BillingCadence.MONTH, thirtyFirst, null, 2);
		assertThat(january.endsOn()).isEqualTo(LocalDate.of(2029, 2, 28)).isEqualTo(february.startsOn());
		assertThat(february.endsOn()).isEqualTo(LocalDate.of(2029, 3, 31)).isEqualTo(march.startsOn());
	}

	@Test
	void aSingleInvoiceScheduleHasOnlyPeriodZero() {
		assertThat(BillingPeriods.period(BillingCadence.SINGLE, MONDAY, null, 0).endsOn()).isEqualTo(MONDAY.plusDays(1));
		assertThatIllegalArgumentException().isThrownBy(() -> BillingPeriods.period(BillingCadence.SINGLE, MONDAY, null, 1));
	}

	@Test
	void aCycleChargesTheRulesSlotsInsideTheCycleAndTheRulesRange() {
		BillingPeriods.Period first = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 14, 0);
		BillingPeriods.Period third = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 14, 2);
		assertThat(BillingPeriods.slotDates(FOUR_WEEKS_MWF, first, Set.of())).hasSize(6)
			.startsWith(MONDAY, MONDAY.plusDays(2), MONDAY.plusDays(4));
		assertThat(BillingPeriods.slotDates(FOUR_WEEKS_MWF, third, Set.of())).isEmpty();
		assertThat(BillingPeriods.afterSchedule(FOUR_WEEKS_MWF, third)).isTrue();
		assertThat(BillingPeriods.afterSchedule(FOUR_WEEKS_MWF, first)).isFalse();
	}

	@Test
	void skippedHolidaysAreNotCharged() {
		BillingPeriods.Period cycle = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 28, 0);
		assertThat(BillingPeriods.slotDates(FOUR_WEEKS_MWF, cycle, Set.of(MONDAY.plusDays(2)))).hasSize(11)
			.doesNotContain(MONDAY.plusDays(2));
	}

	@Test
	void aRuleEveryOtherWeekHasSlotsInEveryOtherWeekOnly() {
		ScheduleRule.Weekly fortnightly = new ScheduleRule.Weekly(MONDAY, null, EnumSet.of(DayOfWeek.TUESDAY),
				LocalTime.of(9, 0), Duration.ofHours(3), 2);
		BillingPeriods.Period cycle = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 28, 0);
		assertThat(BillingPeriods.slotDates(fortnightly, cycle, Set.of())).containsExactly(MONDAY.plusDays(1),
				MONDAY.plusDays(15));
	}

	@Test
	void aLaterPeriodIsIssuedTheLeadTimeBeforeItStartsInTheServiceZone() {
		BillingPeriods.Period second = BillingPeriods.period(BillingCadence.CYCLE, MONDAY, 28, 1);
		assertThat(BillingPeriods.issueAt(second, ADDIS_ABABA, Duration.ofDays(7)))
			.isEqualTo(Instant.parse("2028-09-24T21:00:00Z"));
	}

	@Test
	void anInvoiceIsDueAfterThePaymentTermsOrBeforeItsServiceStartsWhicheverIsSooner() {
		Instant issued = Instant.parse("2028-09-01T06:00:00Z");
		Duration terms = Duration.ofHours(72);
		assertThat(BillingPeriods.dueAt(issued, null, terms)).isEqualTo(issued.plus(terms));
		assertThat(BillingPeriods.dueAt(issued, issued.plus(Duration.ofDays(10)), terms)).isEqualTo(issued.plus(terms));
		assertThat(BillingPeriods.dueAt(issued, issued.plus(Duration.ofHours(20)), terms))
			.isEqualTo(issued.plus(Duration.ofHours(20)));
		assertThat(BillingPeriods.dueAt(issued, issued.minus(Duration.ofHours(1)), terms)).isEqualTo(issued);
	}

	/**
	 * Plan P1.R1: cycles are whole local days, so a cycle across a month end, a leap day or a
	 * year end is still 28 days, and a cycle's invoice is issued its lead time before the cycle's
	 * first local midnight.
	 */
	@Test
	void cyclesAreWholeLocalDaysAcrossMonthEndsLeapDaysAndYearEnds() {
		LocalDate anchor = LocalDate.of(2028, 1, 31);
		BillingPeriods.Period second = BillingPeriods.period(BillingCadence.CYCLE, anchor, 28, 1);
		// 31 January + 28 days is 28 February 2028; + 56 days is 27 March (2028 has a 29 February).
		assertThat(second.startsOn()).isEqualTo(LocalDate.of(2028, 2, 28));
		assertThat(second.endsOn()).isEqualTo(LocalDate.of(2028, 3, 27));
		BillingPeriods.Period yearEnd = BillingPeriods.period(BillingCadence.CYCLE, LocalDate.of(2029, 12, 10), 28, 0);
		assertThat(yearEnd.endsOn()).isEqualTo(LocalDate.of(2030, 1, 7));
		assertThat(BillingPeriods.endOf(yearEnd, ADDIS_ABABA)).isEqualTo(Instant.parse("2030-01-06T21:00:00Z"));
	}

	/**
	 * Plan P1.R1, in a zone with daylight saving (any market's zone may have it): a cycle's bounds
	 * are local midnights, so the cycle is 28 days minus the hour the clocks go forward, and its
	 * visits keep their local start time on either side of the change.
	 */
	@Test
	void aCycleAcrossADaylightSavingChangeKeepsLocalMidnightsAndLocalStartTimes() {
		ZoneId berlin = ZoneId.of("Europe/Berlin");
		// Monday 12 March 2029 to Monday 9 April; clocks go forward on Sunday 25 March.
		BillingPeriods.Period cycle = BillingPeriods.period(BillingCadence.CYCLE, LocalDate.of(2029, 3, 12), 28, 0);
		assertThat(BillingPeriods.startOf(cycle, berlin)).isEqualTo(Instant.parse("2029-03-11T23:00:00Z"));
		assertThat(BillingPeriods.endOf(cycle, berlin)).isEqualTo(Instant.parse("2029-04-08T22:00:00Z"));
		assertThat(Duration.between(BillingPeriods.startOf(cycle, berlin), BillingPeriods.endOf(cycle, berlin)))
			.isEqualTo(Duration.ofDays(28).minusHours(1));
		BillingPeriods.Period next = BillingPeriods.period(BillingCadence.CYCLE, LocalDate.of(2029, 3, 12), 28, 1);
		assertThat(BillingPeriods.issueAt(next, berlin, Duration.ofDays(7)))
			.isEqualTo(Instant.parse("2029-04-01T22:00:00Z"));
		assertThat(BillingPeriods.slotStart(LocalDate.of(2029, 3, 19), LocalTime.of(9, 0), berlin))
			.isEqualTo(Instant.parse("2029-03-19T08:00:00Z"));
		assertThat(BillingPeriods.slotStart(LocalDate.of(2029, 3, 26), LocalTime.of(9, 0), berlin))
			.isEqualTo(Instant.parse("2029-03-26T07:00:00Z"));
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(LocalDate.of(2029, 3, 12), null,
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		assertThat(BillingPeriods.slotDates(mondays, cycle, Set.of())).containsExactly(LocalDate.of(2029, 3, 12),
				LocalDate.of(2029, 3, 19), LocalDate.of(2029, 3, 26), LocalDate.of(2029, 4, 2));
	}

	@Test
	void instantsAreKeptToTheMicrosecond() {
		assertThat(BillingPeriods.micros(Instant.parse("2028-09-01T06:00:00.123456789Z")))
			.isEqualTo(Instant.parse("2028-09-01T06:00:00.123456Z"));
	}

}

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

	@Test
	void instantsAreKeptToTheMicrosecond() {
		assertThat(BillingPeriods.micros(Instant.parse("2028-09-01T06:00:00.123456789Z")))
			.isEqualTo(Instant.parse("2028-09-01T06:00:00.123456Z"));
	}

}

package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

/**
 * Which visits an unpaid hold covers ({@link UnpaidHold}): by the visit's local date in the service
 * location's time zone, never its UTC date. Berlin and São Paulo stand for any market's zone with a
 * daylight-saving change, or a large offset from UTC.
 */
class UnpaidHoldTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

	static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

	@Test
	void nothingIsOnHoldWithoutAFirstDate() {
		assertThat(UnpaidHold.covers(null, Instant.parse("2029-08-06T06:00:00Z"), ADDIS_ABABA)).isFalse();
	}

	@Test
	void aVisitIsOnHoldFromTheFirstDateOn() {
		LocalDate from = LocalDate.of(2029, 8, 6);
		assertThat(UnpaidHold.covers(from, at(2029, 8, 3, 9, 0, ADDIS_ABABA), ADDIS_ABABA)).isFalse();
		assertThat(UnpaidHold.covers(from, at(2029, 8, 6, 0, 0, ADDIS_ABABA), ADDIS_ABABA)).isTrue();
		assertThat(UnpaidHold.covers(from, at(2029, 8, 6, 9, 0, ADDIS_ABABA), ADDIS_ABABA)).isTrue();
		assertThat(UnpaidHold.covers(from, at(2029, 9, 1, 9, 0, ADDIS_ABABA), ADDIS_ABABA)).isTrue();
	}

	@Test
	void theLocalDateCountsNotTheUtcDate() {
		LocalDate from = LocalDate.of(2029, 8, 6);
		// 00:30 on 6 August in Addis Ababa is 21:30 UTC on 5 August: on hold.
		Instant justAfterLocalMidnight = at(2029, 8, 6, 0, 30, ADDIS_ABABA);
		assertThat(justAfterLocalMidnight.atZone(ZoneId.of("UTC")).toLocalDate()).isEqualTo(LocalDate.of(2029, 8, 5));
		assertThat(UnpaidHold.covers(from, justAfterLocalMidnight, ADDIS_ABABA)).isTrue();
		// 22:00 on 5 August in São Paulo is 01:00 UTC on 6 August: not on hold.
		Instant lateEvening = at(2029, 8, 5, 22, 0, SAO_PAULO);
		assertThat(lateEvening.atZone(ZoneId.of("UTC")).toLocalDate()).isEqualTo(from);
		assertThat(UnpaidHold.covers(from, lateEvening, SAO_PAULO)).isFalse();
	}

	@Test
	void theFirstDateHoldsAcrossADaylightSavingChange() {
		// Clocks go forward in Berlin at 02:00 on Sunday 25 March 2029; the day is 23 hours long.
		LocalDate from = LocalDate.of(2029, 3, 25);
		assertThat(UnpaidHold.covers(from, at(2029, 3, 24, 23, 30, BERLIN), BERLIN)).isFalse();
		assertThat(UnpaidHold.covers(from, at(2029, 3, 25, 0, 30, BERLIN), BERLIN)).isTrue();
		assertThat(UnpaidHold.covers(from, at(2029, 3, 25, 3, 30, BERLIN), BERLIN)).isTrue();
		// Clocks go back at 03:00 on Sunday 28 October 2029; 02:30 happens twice, both on the 28th.
		LocalDate autumn = LocalDate.of(2029, 10, 28);
		ZonedDateTime firstHalfPastTwo = ZonedDateTime.of(autumn, LocalTime.of(2, 30), BERLIN);
		assertThat(UnpaidHold.covers(autumn, firstHalfPastTwo.toInstant(), BERLIN)).isTrue();
		assertThat(UnpaidHold.covers(autumn, firstHalfPastTwo.withLaterOffsetAtOverlap().toInstant(), BERLIN)).isTrue();
		assertThat(UnpaidHold.covers(autumn, at(2029, 10, 27, 23, 59, BERLIN), BERLIN)).isFalse();
	}

	@Test
	void aHoldFromTheFirstOfAMonthStartsAfterTheMonthEnds() {
		LocalDate from = LocalDate.of(2028, 3, 1);
		// 2028 is a leap year: 29 February is still before the hold.
		assertThat(UnpaidHold.covers(from, at(2028, 2, 29, 9, 0, ADDIS_ABABA), ADDIS_ABABA)).isFalse();
		assertThat(UnpaidHold.covers(from, at(2028, 3, 1, 9, 0, ADDIS_ABABA), ADDIS_ABABA)).isTrue();
		LocalDate newYear = LocalDate.of(2030, 1, 1);
		assertThat(UnpaidHold.covers(newYear, at(2029, 12, 31, 23, 59, ADDIS_ABABA), ADDIS_ABABA)).isFalse();
		assertThat(UnpaidHold.covers(newYear, at(2030, 1, 1, 0, 0, ADDIS_ABABA), ADDIS_ABABA)).isTrue();
	}

	private static Instant at(int year, int month, int day, int hour, int minute, ZoneId zone) {
		return ZonedDateTime.of(LocalDate.of(year, month, day), LocalTime.of(hour, minute), zone).toInstant();
	}

}

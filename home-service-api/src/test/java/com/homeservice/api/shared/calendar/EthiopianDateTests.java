package com.homeservice.api.shared.calendar;

import static java.time.temporal.ChronoField.DAY_OF_MONTH;
import static java.time.temporal.ChronoField.MONTH_OF_YEAR;
import static java.time.temporal.ChronoField.YEAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.DateTimeException;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.threeten.extra.chrono.EthiopicDate;

class EthiopianDateTests {

	// ThreeTen-Extra uses the same (4d + 1463) / 1461 year formula as EthiopianDate, so agreeing with
	// it is not fully independent; independence comes from the published timeanddate vectors, the
	// nextDay rule check below and the year-length check in the next test.
	@Test
	void everyDayOfTheSupportedRangeAgreesWithTheOracleAndRoundTrips() {
		int days = 0;
		EthiopianDate previous = null;
		for (LocalDate date = EthiopianDate.MIN_GREGORIAN; !date.isAfter(EthiopianDate.MAX_GREGORIAN); date = date
			.plusDays(1)) {
			EthiopianDate ethiopian = EthiopianDate.fromGregorian(date);
			EthiopicDate oracle = EthiopicDate.from(date);

			assertThat(ethiopian.year()).as("year of %s", date).isEqualTo(oracle.get(YEAR));
			assertThat(ethiopian.month()).as("month of %s", date).isEqualTo(oracle.get(MONTH_OF_YEAR));
			assertThat(ethiopian.day()).as("day of %s", date).isEqualTo(oracle.get(DAY_OF_MONTH));
			assertThat(ethiopian.toGregorian()).isEqualTo(date);
			assertThat(EthiopianDate.of(ethiopian.year(), ethiopian.month(), ethiopian.day())).isEqualTo(ethiopian);
			assertThat(ethiopian.dayOfWeek()).isEqualTo(date.getDayOfWeek());
			if (previous != null) {
				assertThat(ethiopian).as("day after %s", previous).isEqualTo(nextDay(previous));
			}
			previous = ethiopian;
			days++;
		}
		assertThat(days).isEqualTo(109_573);
	}

	/** The day after, computed from the calendar rules alone. */
	private static EthiopianDate nextDay(EthiopianDate date) {
		if (date.day() < date.lengthOfMonth()) {
			return EthiopianDate.of(date.year(), date.month(), date.day() + 1);
		}
		if (date.month() < 13) {
			return EthiopianDate.of(date.year(), date.month() + 1, 1);
		}
		return EthiopianDate.of(date.year() + 1, 1, 1);
	}

	@Test
	void everyYearOfTheRangeHasTheRightLengthAndLeapYearsMatchTheOracle() {
		for (int year = 1893; year <= 2192; year++) {
			assertThat(EthiopianDate.isLeapYear(year)).as("leap year %s", year)
				.isEqualTo(EthiopicDate.of(year, 1, 1).isLeapYear());
			if (year < 2192) {
				long length = EthiopianDate.of(year + 1, 1, 1).toGregorian().toEpochDay()
						- EthiopianDate.of(year, 1, 1).toGregorian().toEpochDay();
				assertThat(length).as("length of %s", year).isEqualTo(EthiopianDate.isLeapYear(year) ? 366 : 365);
			}
		}
	}

	@ParameterizedTest
	@CsvSource({ "2011, true", "2015, true", "2019, true", "2016, false", "2017, false", "2018, false", "3, true",
			"-1, true", "0, false" })
	void leapYearIsYearModFourEqualsThree(int year, boolean leap) {
		assertThat(EthiopianDate.isLeapYear(year)).isEqualTo(leap);
	}

	@Test
	void pagumeHasSixDaysInALeapYearAndFiveOtherwise() {
		assertThat(EthiopianDate.of(2015, 13, 6).lengthOfMonth()).isEqualTo(6);
		assertThat(EthiopianDate.of(2016, 13, 5).lengthOfMonth()).isEqualTo(5);
		assertThat(EthiopianDate.of(2016, 12, 30).lengthOfMonth()).isEqualTo(30);
	}

	@Test
	void pagumeSixInACommonYearIsRejected() {
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianDate.of(2016, 13, 6))
			.withMessageContaining("Pagumen 2016 has 5 days");
	}

	@ParameterizedTest
	@CsvSource({ "2017, 0, 1", "2017, 14, 1", "2017, 1, 0", "2017, 1, 31", "2015, 13, 7", "2017, 13, -1" })
	void fieldsOutsideTheCalendarAreRejected(int year, int month, int day) {
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianDate.of(year, month, day));
	}

	@Test
	void ethiopianDatesThatConvertOutsideTheSupportedRangeAreRejected() {
		EthiopianDate first = EthiopianDate.fromGregorian(EthiopianDate.MIN_GREGORIAN);
		EthiopianDate last = EthiopianDate.fromGregorian(EthiopianDate.MAX_GREGORIAN);

		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> EthiopianDate.of(first.year(), first.month(), first.day() - 1))
			.withMessageContaining("outside the supported range");
		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> EthiopianDate.of(last.year(), last.month(), last.day() + 1))
			.withMessageContaining("outside the supported range");
	}

	@Test
	void gregorianDatesOutsideTheSupportedRangeAreRejected() {
		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> EthiopianDate.fromGregorian(EthiopianDate.MIN_GREGORIAN.minusDays(1)));
		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> EthiopianDate.fromGregorian(EthiopianDate.MAX_GREGORIAN.plusDays(1)));
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianDate.fromGregorian(LocalDate.MIN));
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianDate.fromGregorian(LocalDate.MAX));
	}

	@Test
	void monthsAreNumberedOneToThirteen() {
		assertThat(EthiopianMonth.of(1)).isEqualTo(EthiopianMonth.MESKEREM);
		assertThat(EthiopianMonth.of(13)).isEqualTo(EthiopianMonth.PAGUME);
		assertThat(EthiopianDate.of(2017, 5, 11).ethiopianMonth()).isEqualTo(EthiopianMonth.TER);
		for (EthiopianMonth month : EthiopianMonth.values()) {
			assertThat(EthiopianMonth.of(month.number())).isEqualTo(month);
		}
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianMonth.of(0));
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> EthiopianMonth.of(14));
	}

}

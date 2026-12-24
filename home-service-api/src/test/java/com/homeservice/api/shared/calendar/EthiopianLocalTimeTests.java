package com.homeservice.api.shared.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EthiopianLocalTimeTests {

	@Test
	void designExampleShowsEightAmAsTwoLocalTime() {
		assertThat(EthiopianTimeFormatter.formatEnglish(LocalTime.of(8, 0))).isEqualTo("8:00 AM (2:00 local time)");
	}

	@Test
	void everyMinuteOfTheDayIsSixHoursBehindOnATwelveHourClock() {
		for (int minuteOfDay = 0; minuteOfDay < 24 * 60; minuteOfDay++) {
			LocalTime time = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60);
			EthiopianLocalTime local = EthiopianLocalTime.from(time);

			// Local time is international time minus six hours, read on a 12-hour clock.
			int expectedHour = time.minusHours(6).getHour() % 12;
			assertThat(local.hour()).as("hour at %s", time).isEqualTo(expectedHour == 0 ? 12 : expectedHour);
			assertThat(local.minute()).isEqualTo(time.getMinute());
			assertThat(EthiopianTimeFormatter.formatEnglish(time)).as("text at %s", time)
				.matches("(1[0-2]|[1-9]):[0-5]\\d [AP]M \\((1[0-2]|[1-9]):[0-5]\\d local time\\)");
		}
	}

	@ParameterizedTest
	@CsvSource({ "00:00, NIGHT", "05:59, NIGHT", "06:00, MORNING", "11:59, MORNING", "12:00, AFTERNOON",
			"17:59, AFTERNOON", "18:00, EVENING", "23:59, EVENING" })
	void dayPeriodChangesWhereTheLocalClockPassesTwelveAndSix(LocalTime time, EthiopianDayPeriod period) {
		assertThat(EthiopianLocalTime.from(time).dayPeriod()).isEqualTo(period);
	}

	@Test
	void secondsAreDropped() {
		assertThat(EthiopianLocalTime.from(LocalTime.of(8, 0, 59, 999_999_999)))
			.isEqualTo(new EthiopianLocalTime(2, 0, EthiopianDayPeriod.MORNING));
		assertThat(EthiopianTimeFormatter.formatEnglish(LocalTime.of(23, 59, 59))).isEqualTo("11:59 PM (5:59 local time)");
	}

	@ParameterizedTest
	@CsvSource({ "00:00, 12:00 AM", "00:05, 12:05 AM", "09:07, 9:07 AM", "12:00, 12:00 PM", "12:30, 12:30 PM",
			"13:00, 1:00 PM", "23:59, 11:59 PM" })
	void internationalTimeUsesTheTwelveHourClock(LocalTime time, String expected) {
		assertThat(EthiopianTimeFormatter.formatInternationalEnglish(time)).isEqualTo(expected);
	}

	@Test
	void anHourAndDayPeriodAreAcceptedExactlyWhenSomeWallClockTimeHasThem() {
		for (EthiopianDayPeriod period : EthiopianDayPeriod.values()) {
			for (int hour = 1; hour <= 12; hour++) {
				int localHour = hour;
				boolean occurs = IntStream.range(0, 24)
					.mapToObj(h -> EthiopianLocalTime.from(LocalTime.of(h, 0)))
					.anyMatch(local -> local.hour() == localHour && local.dayPeriod() == period);
				if (occurs) {
					assertThat(new EthiopianLocalTime(hour, 0, period).hour()).isEqualTo(hour);
				}
				else {
					assertThatExceptionOfType(DateTimeException.class).as("%s:00 %s", hour, period)
						.isThrownBy(() -> new EthiopianLocalTime(localHour, 0, period));
				}
			}
		}
	}

	@ParameterizedTest
	@CsvSource({ "3, NIGHT", "12, NIGHT", "12, AFTERNOON", "6, MORNING", "11, EVENING" })
	void hourThatDoesNotOccurInTheDayPeriodIsRejected(int hour, EthiopianDayPeriod period) {
		assertThatExceptionOfType(DateTimeException.class).isThrownBy(() -> new EthiopianLocalTime(hour, 0, period))
			.withMessageContaining("has local hours");
	}

	@Test
	void nullDayPeriodIsRejected() {
		assertThatNullPointerException().isThrownBy(() -> new EthiopianLocalTime(2, 0, null)).withMessage("dayPeriod");
	}

	@ParameterizedTest
	@CsvSource({ "0, 0", "13, 0", "1, -1", "1, 60" })
	void fieldsOutsideTheLocalClockAreRejected(int hour, int minute) {
		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> new EthiopianLocalTime(hour, minute, EthiopianDayPeriod.MORNING));
	}

}

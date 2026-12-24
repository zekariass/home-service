package com.homeservice.api.shared.calendar;

import java.time.DateTimeException;
import java.time.LocalTime;

/**
 * A time of day in the Ethiopian local-time convention, where the 12-hour clock starts at 6:00
 * international time (Design §13.2, Appendix A "Local time (Ethiopia)"): 6:00 is 12:00 local time,
 * 7:00 is 1:00 and 8:00 is 2:00; the count starts again at 18:00. Seconds are not shown and are
 * dropped.
 *
 * @param hour the local-time hour, 1 to 12
 * @param minute the minute, 0 to 59, the same as the international time's
 * @param dayPeriod the part of the day, which tells the two daily cycles apart
 */
public record EthiopianLocalTime(int hour, int minute, EthiopianDayPeriod dayPeriod) {

	/**
	 * Validates the fields.
	 * @throws DateTimeException if the hour is not 1 to 12 or the minute not 0 to 59
	 */
	public EthiopianLocalTime {
		if (hour < 1 || hour > 12) {
			throw new DateTimeException("Invalid Ethiopian local-time hour " + hour + ": must be 1 to 12");
		}
		if (minute < 0 || minute > 59) {
			throw new DateTimeException("Invalid minute " + minute + ": must be 0 to 59");
		}
	}

	/**
	 * Converts a wall-clock time.
	 * @param time a wall-clock time in the market's time zone (convert a UTC instant with the
	 * service location's zone first)
	 * @return the same time in the Ethiopian local-time convention
	 */
	public static EthiopianLocalTime from(LocalTime time) {
		int hour = (time.getHour() + 6) % 12;
		return new EthiopianLocalTime(hour == 0 ? 12 : hour, time.getMinute(), EthiopianDayPeriod.of(time));
	}

}

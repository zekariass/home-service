package com.homeservice.api.shared.calendar;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.util.Objects;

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
	 * Validates the fields. The hour must belong to the day period: morning (06:00 to 11:59) and
	 * evening (18:00 to 23:59) are local 12:00 and 1:00 to 5:59; afternoon (12:00 to 17:59) and night
	 * (00:00 to 05:59) are local 6:00 to 11:59.
	 * @throws DateTimeException if the hour is not 1 to 12, the minute not 0 to 59, or the hour does
	 * not occur in the day period (for example 3:00 at night)
	 * @throws NullPointerException if the day period is null
	 */
	public EthiopianLocalTime {
		Objects.requireNonNull(dayPeriod, "dayPeriod");
		if (hour < 1 || hour > 12) {
			throw new DateTimeException("Invalid Ethiopian local-time hour " + hour + ": must be 1 to 12");
		}
		if (minute < 0 || minute > 59) {
			throw new DateTimeException("Invalid minute " + minute + ": must be 0 to 59");
		}
		boolean twelveToFive = hour == 12 || hour <= 5;
		boolean periodStartsAtTwelve = dayPeriod == EthiopianDayPeriod.MORNING || dayPeriod == EthiopianDayPeriod.EVENING;
		if (twelveToFive != periodStartsAtTwelve) {
			throw new DateTimeException("Invalid Ethiopian local time " + hour + ":" + minute + " "
					+ dayPeriod.englishName() + ": the " + dayPeriod.englishName() + " has local hours "
					+ (periodStartsAtTwelve ? "12 and 1 to 5" : "6 to 11"));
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

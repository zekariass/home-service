package com.homeservice.api.shared.calendar;

import java.time.LocalTime;

/**
 * Formats a wall-clock time so the reader cannot mistake which convention is meant: the
 * international 12-hour time first, then the Ethiopian local time, in the wording of Design §13.2,
 * for example {@code "8:00 AM (2:00 local time)"}. Mis-read times cause missed visits.
 * <p>
 * Only English is provided. OPEN-QUESTION (P0.15, https://github.com/zekariass/home-service/pull/10):
 * the Amharic wording of this display has no source yet and needs the owner and a native speaker.
 * Until it is settled, Amharic templates should compose it from {@link EthiopianLocalTime} and
 * {@link EthiopianDayPeriod#amharicName()} rather than from this class.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/11): the English wording below
 * ("AM", "PM", "local time") is hardcoded user-facing text until message files exist (after P0.07);
 * it then moves there.
 */
public final class EthiopianTimeFormatter {

	private EthiopianTimeFormatter() {
	}

	/**
	 * Formats a time in both conventions, in English.
	 * @param time a wall-clock time in the market's time zone
	 * @return for example {@code "8:00 AM (2:00 local time)"}, {@code "12:00 AM (6:00 local time)"}
	 * at midnight and {@code "6:00 PM (12:00 local time)"} at 18:00
	 */
	public static String formatEnglish(LocalTime time) {
		EthiopianLocalTime local = EthiopianLocalTime.from(time);
		return formatInternationalEnglish(time) + " (" + local.hour() + ":" + twoDigits(local.minute())
				+ " local time)";
	}

	/**
	 * Formats a time on the international 12-hour clock, in English.
	 * @param time a wall-clock time
	 * @return for example {@code "8:00 AM"}, {@code "12:00 PM"} at noon and {@code "12:00 AM"} at
	 * midnight
	 */
	public static String formatInternationalEnglish(LocalTime time) {
		int hour = time.getHour() % 12;
		return (hour == 0 ? 12 : hour) + ":" + twoDigits(time.getMinute()) + (time.getHour() < 12 ? " AM" : " PM");
	}

	private static String twoDigits(int value) {
		return value < 10 ? "0" + value : Integer.toString(value);
	}

}

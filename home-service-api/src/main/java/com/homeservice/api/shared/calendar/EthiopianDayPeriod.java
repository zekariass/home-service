package com.homeservice.api.shared.calendar;

import java.time.LocalTime;

/**
 * The part of the day that goes with an Ethiopian local-time hour. The local clock counts 1 to 12
 * twice a day, from 6:00 and from 18:00 international time, so "2:00 local time" needs a day period
 * (or the international time beside it) to say which one is meant.
 * <p>
 * <b>Source.</b> The boundaries are the Amharic ({@code am}) day-period rules of Unicode CLDR
 * release 49.1 ({@code common/supplemental/dayPeriods.xml}: morning1 06:00 to 12:00, afternoon1
 * 12:00 to 18:00, evening1 18:00 to 24:00, night1 00:00 to 06:00). They fall on the same hours where
 * the local clock passes 12 and 6. The Amharic words are CLDR's {@code am} names for those periods
 * (format context, abbreviated width, which the wide width inherits, in {@code common/main/am.xml}).
 * <p>
 * The English words are CLDR's {@code en} stand-alone names for the same periods (abbreviated, narrow
 * and wide widths in {@code common/main/en.xml}); CLDR's {@code en} rules put the boundaries
 * elsewhere, so only the words are taken from there.
 * <p>
 * <b>needs-review</b> (AGENTS.md section 7): a native speaker must confirm that these words, and
 * these boundaries, are what home-service users expect beside a local-time hour.
 */
public enum EthiopianDayPeriod {

	/** 06:00 to 11:59 international time; local 12:00 to 5:59. */
	MORNING("morning", "ጥዋት"),
	/** 12:00 to 17:59 international time; local 6:00 to 11:59. */
	AFTERNOON("afternoon", "ከሰዓት"),
	/** 18:00 to 23:59 international time; local 12:00 to 5:59. */
	EVENING("evening", "በምሽት"),
	/** 00:00 to 05:59 international time; local 6:00 to 11:59. */
	NIGHT("night", "በሌሊት");

	// OPEN-QUESTION (https://github.com/zekariass/home-service/issues/11): hardcoded user-facing names;
	// they move to the i18n message files once those exist (after P0.07).
	private final String englishName;

	private final String amharicName;

	EthiopianDayPeriod(String englishName, String amharicName) {
		this.englishName = englishName;
		this.amharicName = amharicName;
	}

	/**
	 * Returns the day period of a wall-clock time.
	 * @param time a wall-clock time in the market's time zone
	 * @return the day period it falls in
	 */
	public static EthiopianDayPeriod of(LocalTime time) {
		int hour = time.getHour();
		if (hour < 6) {
			return NIGHT;
		}
		if (hour < 12) {
			return MORNING;
		}
		if (hour < 18) {
			return AFTERNOON;
		}
		return EVENING;
	}

	/** @return the English name, for example "morning" */
	public String englishName() {
		return this.englishName;
	}

	/** @return the Amharic name from CLDR, in Ethiopic script (needs-review) */
	public String amharicName() {
		return this.amharicName;
	}

}

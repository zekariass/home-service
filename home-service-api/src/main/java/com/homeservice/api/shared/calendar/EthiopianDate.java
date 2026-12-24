package com.homeservice.api.shared.calendar;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * A date in the Ethiopian calendar (Amete Mihret era), for display only: home-service stores
 * Gregorian dates and UTC instants (Design §13.2, §15.5) and converts them here when a user has
 * chosen Ethiopian calendar display.
 * <p>
 * <b>Calendar rules.</b> A year has 13 months: twelve of 30 days, then Pagume with 5 days, or 6 in
 * a leap year. A year is a leap year when {@code year mod 4 == 3}, so Pagume 6 is the day before a
 * Meskerem 1 that falls on 12 September (the Gregorian year after it is a leap year). Year 1,
 * Meskerem 1 is 29 August 8 CE in the Julian calendar, which is 27 August 8 CE in the proleptic
 * Gregorian calendar.
 * <p>
 * <b>Supported range.</b> Gregorian {@value #MIN_GREGORIAN_TEXT} to {@value #MAX_GREGORIAN_TEXT}.
 * That covers every date the platform shows (birth dates of living people, bookings, receipts and
 * long agreements) with a wide margin, includes the Gregorian non-leap century years 1900 and 2100,
 * and is the range the shared test vectors and the round-trip tests cover for both the Java and
 * the TypeScript implementation. The arithmetic itself is valid outside it, but dates outside it are
 * rejected so the two implementations never disagree on untested ground.
 * <p>
 * The conversion is plain day-count arithmetic, short enough to be mirrored line by line in
 * TypeScript. Tests check it against ThreeTen-Extra's {@code EthiopicDate} as an independent oracle
 * for every day of the range, and against dates from published calendars.
 *
 * @param year the Ethiopian year, for example 2017
 * @param month the month number, 1 (Meskerem) to 13 (Pagume)
 * @param day the day of the month, 1 to 30, or for Pagume 1 to 5 (6 in a leap year)
 */
public record EthiopianDate(int year, int month, int day) {

	static final String MIN_GREGORIAN_TEXT = "1900-01-01";

	static final String MAX_GREGORIAN_TEXT = "2199-12-31";

	/** The first Gregorian date that can be converted. */
	public static final LocalDate MIN_GREGORIAN = LocalDate.parse(MIN_GREGORIAN_TEXT);

	/** The last Gregorian date that can be converted. */
	public static final LocalDate MAX_GREGORIAN = LocalDate.parse(MAX_GREGORIAN_TEXT);

	/** Epoch day (days since 1970-01-01) of year 1, Meskerem 1. */
	private static final long EPOCH_DAY_OF_YEAR_ONE = LocalDate.of(8, 8, 27).toEpochDay();

	private static final int DAYS_IN_FOUR_YEARS = 365 * 4 + 1;

	/**
	 * Validates the fields.
	 * @throws DateTimeException if the month or day does not exist in that year (for example
	 * Pagume 6 in a common year), or the date is outside the supported range
	 */
	public EthiopianDate {
		EthiopianMonth ethiopianMonth = EthiopianMonth.of(month);
		int length = ethiopianMonth.length(isLeapYear(year));
		if (day < 1 || day > length) {
			throw new DateTimeException("Invalid Ethiopian date " + year + "-" + month + "-" + day + ": "
					+ ethiopianMonth.englishName() + " " + year + " has " + length + " days");
		}
		long epochDay = epochDay(year, month, day);
		if (epochDay < MIN_GREGORIAN.toEpochDay() || epochDay > MAX_GREGORIAN.toEpochDay()) {
			throw new DateTimeException("Ethiopian date " + year + "-" + month + "-" + day
					+ " is outside the supported range (Gregorian " + MIN_GREGORIAN + " to " + MAX_GREGORIAN + ")");
		}
	}

	/**
	 * Returns the Ethiopian date with the given fields.
	 * @throws DateTimeException if the date does not exist or is outside the supported range
	 */
	public static EthiopianDate of(int year, int month, int day) {
		return new EthiopianDate(year, month, day);
	}

	/**
	 * Converts a Gregorian date.
	 * @param date a Gregorian date between {@link #MIN_GREGORIAN} and {@link #MAX_GREGORIAN}
	 * @return the same day in the Ethiopian calendar
	 * @throws DateTimeException if the date is outside the supported range
	 */
	public static EthiopianDate fromGregorian(LocalDate date) {
		if (date.isBefore(MIN_GREGORIAN) || date.isAfter(MAX_GREGORIAN)) {
			throw new DateTimeException(
					"Gregorian date " + date + " is outside the supported range " + MIN_GREGORIAN + " to " + MAX_GREGORIAN);
		}
		// Days since year 1, Meskerem 1. Positive throughout the supported range.
		long days = date.toEpochDay() - EPOCH_DAY_OF_YEAR_ONE;
		// Every 4-year cycle has 1461 days and ends with the leap year (year mod 4 == 3 has 366 days).
		int year = (int) ((4 * days + 1463) / DAYS_IN_FOUR_YEARS);
		int dayOfYear = (int) (days - daysBeforeYear(year));
		return new EthiopianDate(year, dayOfYear / 30 + 1, dayOfYear % 30 + 1);
	}

	/**
	 * Returns whether an Ethiopian year is a leap year, in which Pagume has 6 days.
	 * @param year an Ethiopian year
	 * @return {@code true} when {@code year mod 4 == 3}
	 */
	public static boolean isLeapYear(int year) {
		return Math.floorMod(year, 4) == 3;
	}

	/** @return the same day in the Gregorian calendar */
	public LocalDate toGregorian() {
		return LocalDate.ofEpochDay(epochDay(this.year, this.month, this.day));
	}

	/** @return the month */
	public EthiopianMonth ethiopianMonth() {
		return EthiopianMonth.of(this.month);
	}

	/** @return whether this date's year is a leap year */
	public boolean isLeapYear() {
		return isLeapYear(this.year);
	}

	/** @return the number of days in this date's month */
	public int lengthOfMonth() {
		return ethiopianMonth().length(isLeapYear());
	}

	/** @return the day of the week, which is the same in both calendars */
	public DayOfWeek dayOfWeek() {
		return toGregorian().getDayOfWeek();
	}

	private static long epochDay(int year, int month, int day) {
		return EPOCH_DAY_OF_YEAR_ONE + daysBeforeYear(year) + 30L * (month - 1) + (day - 1);
	}

	/** Days from year 1, Meskerem 1 to the given year's Meskerem 1. */
	private static long daysBeforeYear(int year) {
		return 365L * (year - 1) + Math.floorDiv(year, 4);
	}

}

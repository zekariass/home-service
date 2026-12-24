package com.homeservice.api.communications.template;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Date;

import com.ibm.icu.text.DateFormat;
import com.ibm.icu.util.TimeZone;
import com.ibm.icu.util.ULocale;

import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.shared.calendar.EthiopianDate;
import com.homeservice.api.shared.calendar.EthiopianLocalTime;
import com.homeservice.api.shared.calendar.EthiopianMonth;
import com.homeservice.api.shared.calendar.EthiopianTimeFormatter;

/**
 * Turns a {@link TemplateArgument} into the value ICU MessageFormat inserts: text and numbers as
 * they are, dates and times as text in the market's {@link CalendarDisplay}.
 * <p>
 * Ethiopian dates and local time come from {@code shared.calendar}, the single implementation the
 * TypeScript twin mirrors. Gregorian dates and international times are ICU's CLDR formats for the
 * language, always in the Gregorian calendar.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24, and
 * https://github.com/zekariass/home-service/issues/11 for the wording of {@code shared.calendar}):
 * the layout of an Ethiopian date ("Tahsas 15, 2019 (December 24, 2026)") and of an Amharic time
 * ("2:00 ጥዋት (08:00)", the local time with the international 24-hour time alongside, so that
 * CLDR's Amharic AM and PM words are not shown next to the local day period) are not settled.
 * needs-review: a native speaker must confirm both before customers see them.
 */
final class TemplateValueFormatter {

	private TemplateValueFormatter() {
	}

	static Object value(TemplateArgument argument, ULocale locale, CalendarDisplay display) {
		return switch (argument) {
			case TemplateArgument.Text text -> text.value();
			case TemplateArgument.Number number -> number.value();
			case TemplateArgument.Date date -> formatDate(date.value(), locale, display);
			case TemplateArgument.Time time -> formatTime(time.value(), locale, display);
		};
	}

	static String formatDate(LocalDate date, ULocale locale, CalendarDisplay display) {
		String gregorian = gregorianDate(date, locale);
		if (display == CalendarDisplay.INTERNATIONAL) {
			return gregorian;
		}
		EthiopianDate ethiopian = EthiopianDate.fromGregorian(date);
		EthiopianMonth month = ethiopian.ethiopianMonth();
		String monthName = isAmharic(locale) ? month.amharicName() : month.englishName();
		return monthName + " " + ethiopian.day() + ", " + ethiopian.year() + " (" + gregorian + ")";
	}

	static String formatTime(LocalTime time, ULocale locale, CalendarDisplay display) {
		if (display == CalendarDisplay.INTERNATIONAL) {
			return format(DateFormat.getTimeInstance(DateFormat.SHORT, gregorian(locale)), time);
		}
		if (!isAmharic(locale)) {
			return EthiopianTimeFormatter.formatEnglish(time);
		}
		EthiopianLocalTime local = EthiopianLocalTime.from(time);
		return local.hour() + ":" + twoDigits(local.minute()) + " " + local.dayPeriod().amharicName() + " ("
				+ twoDigits(time.getHour()) + ":" + twoDigits(time.getMinute()) + ")";
	}

	private static String gregorianDate(LocalDate date, ULocale locale) {
		DateFormat format = DateFormat.getDateInstance(DateFormat.LONG, gregorian(locale));
		format.setTimeZone(TimeZone.GMT_ZONE);
		return plainSpaces(format.format(Date.from(date.atStartOfDay(ZoneOffset.UTC).toInstant())));
	}

	private static String format(DateFormat format, LocalTime time) {
		format.setTimeZone(TimeZone.GMT_ZONE);
		return plainSpaces(format.format(Date.from(time.atDate(LocalDate.EPOCH).atOffset(ZoneOffset.UTC).toInstant())));
	}

	/**
	 * CLDR puts no-break spaces (U+202F, U+00A0) in some formats, for example between "8:00" and
	 * "AM". They are outside the GSM 7-bit alphabet, so one of them would make a whole SMS use the
	 * costlier UCS-2 encoding.
	 */
	private static String plainSpaces(String text) {
		return text.replace('\u202f', ' ').replace('\u00a0', ' ');
	}

	private static ULocale gregorian(ULocale locale) {
		return locale.setKeywordValue("calendar", "gregorian");
	}

	private static boolean isAmharic(ULocale locale) {
		return "am".equals(locale.getLanguage());
	}

	private static String twoDigits(int value) {
		return value < 10 ? "0" + value : Integer.toString(value);
	}

}

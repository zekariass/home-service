package com.homeservice.api.catalogue.forms;

import java.math.BigDecimal;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/**
 * Value rules shared by the definition reader and the answer validator, written out by hand (no
 * {@code java.time} parsing, no locale or time-zone dependent code) so the TypeScript validator
 * can implement exactly the same ones.
 */
final class FormValues {

	/**
	 * Question ids, section ids, option codes, units and dimension keys. {@code constructor} is
	 * the one {@code Object.prototype} property name this pattern would otherwise allow, so a
	 * JavaScript client that looks answers or options up by key can never find an inherited one.
	 */
	static final Pattern ID = Pattern.compile("(?!constructor$)[a-z][a-z0-9_]{0,39}");

	/**
	 * Languages of label texts: a BCP 47-style tag, region and script subtags allowed, not checked
	 * against the market's languages (catalogue texts, unlike labels, must be a two- or
	 * three-letter code the market offers).
	 * OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/36, open question 1):
	 * whether form label languages should be limited to the platform's code format, or to the
	 * market's languages, is a localisation decision; this is the provisional behaviour.
	 */
	static final Pattern LANGUAGE_TAG = Pattern.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*");

	private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

	private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

	/** Spaces, tabs, carriage returns and line feeds only: nothing else counts as blank. */
	private static final Pattern BLANK = Pattern.compile("[ \t\r\n]*");

	private FormValues() {
	}

	static boolean isId(JsonNode node) {
		return node.isString() && ID.matcher(node.stringValue()).matches();
	}

	/** {@code YYYY-MM-DD} naming a real date of the proleptic Gregorian calendar. */
	static boolean isDate(String value) {
		if (!DATE.matcher(value).matches()) {
			return false;
		}
		int year = Integer.parseInt(value.substring(0, 4));
		int month = Integer.parseInt(value.substring(5, 7));
		int day = Integer.parseInt(value.substring(8, 10));
		return month >= 1 && month <= 12 && day >= 1 && day <= daysInMonth(year, month);
	}

	/** {@code HH:mm} from 00:00 to 23:59. */
	static boolean isTime(String value) {
		return TIME.matcher(value).matches();
	}

	/** Whether a text answer or label counts as blank (unanswered, for an answer). */
	static boolean isBlank(String value) {
		return BLANK.matcher(value).matches();
	}

	/**
	 * Whether a text answer or label can be stored: no control character U+0000 to U+001F other
	 * than tab, line feed and carriage return, and no UTF-16 surrogate without its pair.
	 */
	static boolean isStorableText(String value) {
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') {
				return false;
			}
			if (Character.isHighSurrogate(c)) {
				if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
					return false;
				}
				i++;
			}
			else if (Character.isLowSurrogate(c)) {
				return false;
			}
		}
		return true;
	}

	static int codePoints(String value) {
		return value.codePointCount(0, value.length());
	}

	/**
	 * The integer a definition's JSON number holds, or {@code null} if it is not a number with an
	 * integral value that fits a {@code long}. {@code 2} and {@code 2.0} are both 2, as in
	 * JavaScript.
	 */
	static @Nullable Long integer(JsonNode node) {
		if (!node.isNumber()) {
			return null;
		}
		try {
			BigDecimal value = node.decimalValue();
			if (value.signum() != 0 && value.stripTrailingZeros().scale() > 0) {
				return null;
			}
			return value.longValueExact();
		}
		catch (ArithmeticException | NumberFormatException ex) {
			return null;
		}
	}

	private static int daysInMonth(int year, int month) {
		return switch (month) {
			case 2 -> ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) ? 29 : 28;
			case 4, 6, 9, 11 -> 30;
			default -> 31;
		};
	}

}

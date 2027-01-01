package com.homeservice.api.markets;

import java.util.List;

/**
 * The content of a market's {@code general} settings section (markets.yaml
 * GeneralSettingsContent; config type {@code markets.general}, key {@code default}): names,
 * currency and customer rounding, currency display, languages and the default one, time zone,
 * calendar display and time-of-day conventions. Stored as one canonical JSON document in a
 * versioned configuration (P0.20). Enumerated values are kept as the contract's strings and
 * checked by {@link GeneralSettingsRules}.
 */
public record GeneralSettings(String section, String name, List<Text> names, String defaultCurrency,
		Rounding customerRounding, String currencyDisplay, List<String> languages, String defaultLanguage,
		String timeZone, CalendarDisplay calendarDisplay, TimeOfDay timeOfDay) {

	public static final String SECTION = "general";

	public GeneralSettings {
		names = List.copyOf(names);
		languages = List.copyOf(languages);
	}

	/** A text in one language; {@code needsReview} until a native speaker checked it. */
	public record Text(String language, String text, boolean needsReview) {

	}

	/** Customer-facing rounding: a mode and an increment in major units, as a decimal string. */
	public record Rounding(String mode, String increment) {

	}

	public record CalendarDisplay(List<String> calendars, boolean gregorianAlongside) {

		public CalendarDisplay {
			calendars = List.copyOf(calendars);
		}

	}

	public record TimeOfDay(List<String> conventions, String clock) {

		public TimeOfDay {
			conventions = List.copyOf(conventions);
		}

	}

}

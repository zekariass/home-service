package com.homeservice.api.markets;

import java.util.List;

/**
 * The content of a market's {@code general} settings section (markets.yaml
 * GeneralSettingsContent; config type {@code markets.general}, key {@code default}): names,
 * currency and customer rounding, currency display, languages and the default one, time zone,
 * calendar display and time-of-day conventions. Stored as one canonical JSON document in a
 * versioned configuration (P0.20) and checked by {@link GeneralSettingsRules}.
 */
public record GeneralSettings(String section, String name, List<SettingsText> names, String defaultCurrency,
		CustomerRounding customerRounding, CurrencyDisplay currencyDisplay, List<String> languages, String defaultLanguage,
		String timeZone, CalendarDisplay calendarDisplay, TimeOfDay timeOfDay) implements MarketSettingsContent {

	public static final String SECTION = "general";

	public GeneralSettings {
		names = List.copyOf(names);
		languages = List.copyOf(languages);
	}

	/** Customer-facing rounding: a mode and an increment in major units, as a decimal string. */
	public record CustomerRounding(SettingsRoundingMode mode, String increment) {

	}

	/** How amounts show the currency (markets.yaml CurrencyDisplay). */
	public enum CurrencyDisplay {

		CODE, SYMBOL, NARROW_SYMBOL

	}

	/** A calendar dates can be displayed in (customer.yaml CalendarDisplay). */
	public enum Calendar {

		GREGORIAN, ETHIOPIAN

	}

	/** A time-of-day convention (markets.yaml MarketTimeOfDay). */
	public enum TimeOfDayConvention {

		INTERNATIONAL, ETHIOPIAN

	}

	public enum Clock {

		H12, H24

	}

	public record CalendarDisplay(List<Calendar> calendars, Boolean gregorianAlongside) {

		public CalendarDisplay {
			calendars = List.copyOf(calendars);
		}

	}

	public record TimeOfDay(List<TimeOfDayConvention> conventions, Clock clock) {

		public TimeOfDay {
			conventions = List.copyOf(conventions);
		}

	}

}

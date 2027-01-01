package com.homeservice.api.markets;

import java.time.LocalTime;
import java.time.MonthDay;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.homeservice.api.markets.MarketSetupException.InputError;
import org.springframework.stereotype.Component;

/**
 * The checks of a settings section's content against the market (markets.yaml
 * createAdminMarketSettingsDraft, its 422 codes), each problem with its JSON pointer under
 * {@code /content}. Run under the market row lock, with the market as that lock returned it.
 * <p>
 * Every section of the markets module is validated: {@code general} ({@link GeneralSettingsRules},
 * plus what the market's record fixes), {@code phone}, {@code address}, {@code id-types},
 * {@code calendar} and the legal documents here, and {@code tax}, {@code invoice-numbering},
 * {@code payments}, {@code payouts} and {@code messaging} by {@link MoneySettingsRules}. Missing
 * translations and unset secrets are not refused: the Market Pack shows them.
 */
@Component
class MarketSettingsRules {

	static final String AT = "/content";

	private static final String INVALID = "invalid";

	private static final Pattern FIELD_KEY = Pattern.compile("[a-z][a-z0-9_]{0,39}");

	private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,39}");

	private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

	private static final Set<String> NUMBERING_REGIONS = PhoneNumberUtil.getInstance().getSupportedRegions();

	private final GeneralSettingsRules general;

	private final MoneySettingsRules money;

	MarketSettingsRules(GeneralSettingsRules general, MoneySettingsRules money) {
		this.general = general;
		this.money = money;
	}

	/**
	 * The market as the rules need it: its code, its status and what its record holds today, from
	 * the row the set-up write locked.
	 */
	record Market(String code, MarketStatus status, String name, String defaultCurrency, List<String> languages,
			String defaultLanguage, String timeZone) {

		Market {
			languages = List.copyOf(languages);
		}

	}

	/** Every problem of the content for the market; empty if it is acceptable. */
	List<InputError> problems(MarketSettingsContent content, Market market) {
		List<InputError> errors = new ArrayList<>();
		switch (content) {
			case GeneralSettings settings -> general(settings, market, errors);
			case PhoneSettings settings -> phone(settings, errors);
			case AddressSettings settings -> address(settings, market, errors);
			case IdTypesSettings settings -> idTypes(settings, market, errors);
			case CalendarSettings settings -> calendar(settings, market, errors);
			case LegalDocumentSettings settings -> legal(settings, market, errors);
			case TaxSettings settings -> this.money.check(settings, market, errors);
			case InvoiceNumberingSettings settings -> this.money.check(settings, market, errors);
			case PaymentsSettings settings -> this.money.check(settings, market, errors);
			case PayoutsSettings settings -> this.money.check(settings, market, errors);
			case MessagingSettings settings -> this.money.check(settings, market, errors);
			// A module section has no section of this module (404 before this).
			case ModuleSettings settings -> errors.add(new InputError(AT + "/section", "not_supported"));
		}
		return errors;
	}

	/**
	 * {@link GeneralSettingsRules}, and the fields the market's record holds. Q3 (decided): on a LIVE
	 * market the currency never changes ({@code fixed_when_live}).
	 * <p>
	 * OPEN-QUESTION: P1.Y1-2a, general and the market's record, https://github.com/zekariass/home-service/pull/124. The market's record (name, currency, languages, default language, time zone),
	 * which the public operations and other modules read, does not yet follow the {@code general}
	 * version in effect, so a version that differs from it there is refused with
	 * {@code not_supported} (fail closed) rather than taking effect only in part.
	 */
	private void general(GeneralSettings settings, Market market, List<InputError> errors) {
		errors.addAll(this.general.problems(settings, AT));
		if (!settings.defaultCurrency().equals(market.defaultCurrency())) {
			errors.add(new InputError(AT + "/defaultCurrency",
					market.status() == MarketStatus.LIVE ? "fixed_when_live" : "not_supported"));
		}
		if (!settings.name().equals(market.name())) {
			errors.add(new InputError(AT + "/name", "not_supported"));
		}
		if (!settings.languages().equals(market.languages())) {
			errors.add(new InputError(AT + "/languages", "not_supported"));
		}
		if (!settings.defaultLanguage().equals(market.defaultLanguage())) {
			errors.add(new InputError(AT + "/defaultLanguage", "not_supported"));
		}
		if (!settings.timeZone().equals(market.timeZone())) {
			errors.add(new InputError(AT + "/timeZone", "not_supported"));
		}
	}

	private static void phone(PhoneSettings settings, List<InputError> errors) {
		List<String> regions = settings.numberingRegions();
		if (regions.isEmpty()) {
			errors.add(new InputError(AT + "/numberingRegions", INVALID));
		}
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < regions.size(); i++) {
			String at = AT + "/numberingRegions/" + i;
			if (!seen.add(regions.get(i))) {
				errors.add(new InputError(at, INVALID));
			}
			else if (!NUMBERING_REGIONS.contains(regions.get(i))) {
				errors.add(new InputError(at, "unknown_numbering_region"));
			}
		}
	}

	private static void address(AddressSettings settings, Market market, List<InputError> errors) {
		if (settings.fields().isEmpty()) {
			errors.add(new InputError(AT + "/fields", INVALID));
		}
		Set<String> keys = new HashSet<>();
		for (int i = 0; i < settings.fields().size(); i++) {
			AddressSettings.AddressFieldSetting field = settings.fields().get(i);
			String at = AT + "/fields/" + i;
			if (!FIELD_KEY.matcher(field.key()).matches()) {
				errors.add(new InputError(at + "/key", INVALID));
			}
			else if (!keys.add(field.key())) {
				errors.add(new InputError(at + "/key", "duplicate_code"));
			}
			Integer maxLength = field.maxLength();
			boolean text = field.inputType() == AddressInputType.TEXT;
			if (text ? (maxLength == null || maxLength < 1 || maxLength > 1000) : maxLength != null) {
				errors.add(new InputError(at + "/maxLength", INVALID));
			}
			GeneralSettingsRules.checkTexts(field.labels(), market.languages(), at + "/labels", errors);
		}
	}

	private static void idTypes(IdTypesSettings settings, Market market, List<InputError> errors) {
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < settings.types().size(); i++) {
			IdTypesSettings.IdTypeSetting type = settings.types().get(i);
			String at = AT + "/types/" + i;
			code(type.code(), codes, at + "/code", errors);
			GeneralSettingsRules.checkTexts(type.names(), market.languages(), at + "/names", errors);
		}
	}

	private static void calendar(CalendarSettings settings, Market market, List<InputError> errors) {
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < settings.holidays().size(); i++) {
			CalendarSettings.HolidaySetting holiday = settings.holidays().get(i);
			String at = AT + "/holidays/" + i;
			code(holiday.code(), codes, at + "/code", errors);
			GeneralSettingsRules.checkTexts(holiday.names(), market.languages(), at + "/names", errors);
			holidayRule(holiday, at, errors);
		}
		List<Interval> intervals = new ArrayList<>();
		for (int i = 0; i < settings.businessHours().size(); i++) {
			CalendarSettings.BusinessHoursSetting hours = settings.businessHours().get(i);
			String at = AT + "/businessHours/" + i;
			boolean valid = true;
			if (hours.dayOfWeek() < 1 || hours.dayOfWeek() > 7) {
				errors.add(new InputError(at + "/dayOfWeek", INVALID));
				valid = false;
			}
			LocalTime opens = time(hours.opensAt(), at + "/opensAt", errors);
			LocalTime closes = time(hours.closesAt(), at + "/closesAt", errors);
			if (opens != null && closes != null && !opens.isBefore(closes)) {
				errors.add(new InputError(at + "/closesAt", INVALID));
				valid = false;
			}
			if (valid && opens != null && closes != null) {
				intervals.add(new Interval(hours.dayOfWeek(), opens, closes, at));
			}
		}
		intervals.sort(Comparator.comparing(Interval::dayOfWeek).thenComparing(Interval::opens));
		// In order of day and opening time, an interval overlaps an earlier one of its day if it opens
		// before the latest closing time so far.
		LocalTime latestClose = null;
		int day = 0;
		for (Interval current : intervals) {
			if (current.dayOfWeek() != day) {
				day = current.dayOfWeek();
				latestClose = null;
			}
			if (latestClose != null && current.opens().isBefore(latestClose)) {
				errors.add(new InputError(current.at(), "overlapping_hours"));
			}
			if (latestClose == null || current.closes().isAfter(latestClose)) {
				latestClose = current.closes();
			}
		}
	}

	/**
	 * A fixed rule names a day that exists (GREGORIAN_FIXED a Gregorian month and day, 29 February
	 * included; ETHIOPIAN_FIXED months 1 to 12 of 30 days and Pagume, month 13, of at most 6) and
	 * no announced dates; ANNOUNCED names no month or day and each date once.
	 */
	private static void holidayRule(CalendarSettings.HolidaySetting holiday, String at, List<InputError> errors) {
		List<java.time.LocalDate> announced = Objects.requireNonNullElse(holiday.announcedDates(), List.of());
		if (holiday.dateRule() == HolidayDateRule.ANNOUNCED) {
			if (holiday.month() != null || holiday.day() != null) {
				errors.add(new InputError(at + "/dateRule", "invalid_rule"));
			}
			if (new HashSet<>(announced).size() != announced.size()) {
				errors.add(new InputError(at + "/announcedDates", INVALID));
			}
			return;
		}
		Integer month = holiday.month();
		Integer day = holiday.day();
		boolean exists = month != null && day != null && ((holiday.dateRule() == HolidayDateRule.GREGORIAN_FIXED)
				? gregorianDayExists(month, day) : ethiopianDayExists(month, day));
		if (!exists) {
			errors.add(new InputError(at + "/dateRule", "invalid_rule"));
		}
		if (!announced.isEmpty()) {
			errors.add(new InputError(at + "/announcedDates", INVALID));
		}
	}

	private static boolean gregorianDayExists(int month, int day) {
		try {
			MonthDay.of(month, day);
			return true;
		}
		catch (java.time.DateTimeException ex) {
			return false;
		}
	}

	private static boolean ethiopianDayExists(int month, int day) {
		return month >= 1 && month <= 13 && day >= 1 && day <= ((month == 13) ? 6 : 30);
	}

	private static void legal(LegalDocumentSettings settings, Market market, List<InputError> errors) {
		if (settings.texts().isEmpty()) {
			errors.add(new InputError(AT + "/texts", INVALID));
		}
		Set<String> languages = new HashSet<>();
		for (int i = 0; i < settings.texts().size(); i++) {
			LegalDocumentSettings.LegalText text = settings.texts().get(i);
			String at = AT + "/texts/" + i;
			if (!languages.add(text.language())) {
				errors.add(new InputError(at + "/language", INVALID));
			}
			else if (!market.languages().contains(text.language())) {
				errors.add(new InputError(at + "/language", "language_not_enabled"));
			}
			if (text.title().isBlank() || text.title().length() > 200) {
				errors.add(new InputError(at + "/title", INVALID));
			}
			if (text.body().isBlank() || text.body().length() > 200_000) {
				errors.add(new InputError(at + "/body", INVALID));
			}
		}
	}

	private static void code(String code, Set<String> seen, String at, List<InputError> errors) {
		if (!CODE.matcher(code).matches()) {
			errors.add(new InputError(at, INVALID));
		}
		else if (!seen.add(code)) {
			errors.add(new InputError(at, "duplicate_code"));
		}
	}

	private static @org.jspecify.annotations.Nullable LocalTime time(String value, String at, List<InputError> errors) {
		if (!TIME.matcher(value).matches()) {
			errors.add(new InputError(at, INVALID));
			return null;
		}
		try {
			return LocalTime.parse(value);
		}
		catch (DateTimeParseException ex) {
			errors.add(new InputError(at, INVALID));
			return null;
		}
	}

	private record Interval(int dayOfWeek, LocalTime opens, LocalTime closes, String at) {

	}

}

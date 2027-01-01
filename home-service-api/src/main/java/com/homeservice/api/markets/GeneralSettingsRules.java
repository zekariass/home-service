package com.homeservice.api.markets;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.CurrencyRepository;
import com.homeservice.api.markets.persistence.LanguageRepository;
import org.springframework.stereotype.Component;

/**
 * The checks of a {@code general} section's content (markets.yaml GeneralSettingsContent and the
 * 422 codes of {@code createAdminMarket}): currency and languages from the platform reference data,
 * a real IANA time zone, a default language among the market's, names only in its languages, and a
 * rounding increment that is a multiple of the currency's minor unit. There is no default rounding
 * (Q5): the content always names one.
 */
@Component
class GeneralSettingsRules {

	static final Set<String> ROUNDING_MODES = Set.of("UP", "DOWN", "HALF_UP", "HALF_EVEN");

	static final Set<String> CURRENCY_DISPLAYS = Set.of("CODE", "SYMBOL", "NARROW_SYMBOL");

	static final Set<String> CALENDARS = Set.of("GREGORIAN", "ETHIOPIAN");

	static final Set<String> TIME_OF_DAY_CONVENTIONS = Set.of("INTERNATIONAL", "ETHIOPIAN");

	static final Set<String> CLOCKS = Set.of("H12", "H24");

	/** At most 18 digits before and after the point: bounded, so a long string is refused cheaply. */
	private static final Pattern INCREMENT = Pattern.compile("[0-9]{1,18}(\\.[0-9]{1,18})?");

	private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*");

	private static final String INVALID = "invalid";

	private final CurrencyRepository currencies;

	private final LanguageRepository languages;

	GeneralSettingsRules(CurrencyRepository currencies, LanguageRepository languages) {
		this.currencies = currencies;
		this.languages = languages;
	}

	/** Every problem of the content, each with its JSON pointer under {@code prefix}; empty if none. */
	List<InputError> problems(GeneralSettings general, String prefix) {
		List<InputError> errors = new ArrayList<>();
		if (!GeneralSettings.SECTION.equals(general.section())) {
			errors.add(new InputError(prefix + "/section", "section_mismatch"));
		}
		if (general.name().isBlank() || general.name().length() > 100) {
			errors.add(new InputError(prefix + "/name", INVALID));
		}
		Optional<CurrencyEntity> currency = this.currencies.findById(general.defaultCurrency());
		if (currency.isEmpty()) {
			errors.add(new InputError(prefix + "/defaultCurrency", "unknown_currency"));
		}
		checkRounding(general.customerRounding(), currency, prefix + "/customerRounding", errors);
		if (!CURRENCY_DISPLAYS.contains(general.currencyDisplay())) {
			errors.add(new InputError(prefix + "/currencyDisplay", INVALID));
		}
		checkLanguages(general, prefix, errors);
		if (!isRegionZone(general.timeZone())) {
			errors.add(new InputError(prefix + "/timeZone", "unknown_time_zone"));
		}
		checkChoices(general.calendarDisplay().calendars(), CALENDARS, prefix + "/calendarDisplay/calendars", errors);
		checkChoices(general.timeOfDay().conventions(), TIME_OF_DAY_CONVENTIONS, prefix + "/timeOfDay/conventions",
				errors);
		if (!CLOCKS.contains(general.timeOfDay().clock())) {
			errors.add(new InputError(prefix + "/timeOfDay/clock", INVALID));
		}
		return errors;
	}

	private static void checkRounding(GeneralSettings.Rounding rounding, Optional<CurrencyEntity> currency, String at,
			List<InputError> errors) {
		if (!ROUNDING_MODES.contains(rounding.mode())) {
			errors.add(new InputError(at + "/mode", INVALID));
		}
		if (!INCREMENT.matcher(rounding.increment()).matches()
				|| new BigDecimal(rounding.increment()).signum() <= 0) {
			errors.add(new InputError(at + "/increment", INVALID));
			return;
		}
		int decimals = Math.max(0, new BigDecimal(rounding.increment()).stripTrailingZeros().scale());
		if (currency.isPresent() && decimals > currency.get().getExponent()) {
			errors.add(new InputError(at + "/increment", "rounding_not_aligned"));
		}
	}

	private void checkLanguages(GeneralSettings general, String prefix, List<InputError> errors) {
		List<String> enabled = general.languages();
		if (enabled.isEmpty()) {
			errors.add(new InputError(prefix + "/languages", INVALID));
		}
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < enabled.size(); i++) {
			String code = enabled.get(i);
			if (!seen.add(code)) {
				errors.add(new InputError(prefix + "/languages/" + i, INVALID));
			}
			else if (!LANGUAGE.matcher(code).matches() || !this.languages.existsById(code)) {
				errors.add(new InputError(prefix + "/languages/" + i, "unknown_language"));
			}
		}
		if (!enabled.contains(general.defaultLanguage())) {
			errors.add(new InputError(prefix + "/defaultLanguage", "default_language_not_enabled"));
		}
		Set<String> named = new HashSet<>();
		for (int i = 0; i < general.names().size(); i++) {
			GeneralSettings.Text text = general.names().get(i);
			String at = prefix + "/names/" + i;
			if (!named.add(text.language())) {
				errors.add(new InputError(at + "/language", INVALID));
			}
			else if (!enabled.contains(text.language())) {
				errors.add(new InputError(at + "/language", "language_not_enabled"));
			}
			if (text.text().isBlank() || text.text().length() > 200) {
				errors.add(new InputError(at + "/text", INVALID));
			}
		}
	}

	private static void checkChoices(List<String> values, Set<String> allowed, String at, List<InputError> errors) {
		if (values.isEmpty() || new HashSet<>(values).size() != values.size()) {
			errors.add(new InputError(at, INVALID));
			return;
		}
		for (int i = 0; i < values.size(); i++) {
			if (!allowed.contains(values.get(i))) {
				errors.add(new InputError(at + "/" + i, INVALID));
			}
		}
	}

	/** An IANA region zone such as Africa/Addis_Ababa; offsets such as +03:00 are not accepted. */
	private static boolean isRegionZone(String zone) {
		return zone.length() <= 64 && ZoneId.getAvailableZoneIds().contains(zone);
	}

}

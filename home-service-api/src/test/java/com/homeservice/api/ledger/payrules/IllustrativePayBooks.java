package com.homeservice.api.ledger.payrules;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Pay books for tests. <b>Every value here is illustrative</b>: the provider employment model
 * (decision D1, Plan §3) is not decided, so none of these rates, amounts, multipliers, shares,
 * paid-time steps or rounding rules is a business value.
 */
final class IllustrativePayBooks {

	/** The seeded currencies' exponents (markets module migrations). */
	static final CurrencyDefinitions CURRENCIES = code -> Optional
		.ofNullable(Map.of("ETB", new CurrencyDefinition("ETB", 2), "UGX", new CurrencyDefinition("UGX", 0)).get(code));

	/** The plausibility limit of one evaluation, as the illustrative default of the properties. */
	static final Duration MAX_WORK_PERIOD = Duration.ofHours(24);

	static final PayBookVersion VERSION = new PayBookVersion(new ConfigVersionRef("ledger.pay-book", "standard", 3),
			"0".repeat(64));

	/** Hourly pay by certification level, a holiday multiplier, allowances and a late-cancellation share. */
	static final String ETB_HOURLY = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "senior-hourly", "type": "HOURLY_RATE", "rate": "80.00",
			    "when": {"certificationLevels": ["level-2"]}},
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "public-holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "1.5"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"},
			   {"id": "deep-clean-kit", "type": "ALLOWANCE", "amount": "25.00", "when": {"jobTypes": ["cleaning.deep"]}},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "50", "basis": "BASE_PAY"}]}
			""";

	/** A shift rate for placements, a per-job rate for a handyman job, and an hourly default. */
	static final String ETB_MIXED = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT1M", "mode": "DOWN"},
			 "rules": [
			   {"id": "live-out-shift", "type": "SHIFT_RATE", "amount": "450.00",
			    "when": {"jobTypes": ["placement.live-out"]}},
			   {"id": "tv-mount", "type": "PER_JOB", "amount": "300.00", "when": {"jobTypes": ["handyman.tv-mount"]}},
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "shift-holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "2",
			    "when": {"jobTypes": ["placement.live-out"]}},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "25",
			    "basis": "BASE_PAY_AND_ALLOWANCES"}]}
			""";

	/** A commission model: the platform keeps 20 % of the commissionable amount. */
	static final String ETB_COMMISSION = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "rules": [
			   {"id": "commission", "type": "COMMISSION_PERCENTAGE", "percent": "20"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "50",
			    "basis": "BASE_PAY_AND_ALLOWANCES"}]}
			""";

	/** Uganda: a currency without minor units, paid per minute. */
	static final String UGX_HOURLY = """
			{"currency": "UGX", "rounding": {"mode": "HALF_UP", "increment": "1"},
			 "paidTime": {"step": "PT1M", "mode": "DOWN"},
			 "rules": [
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "3500"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "2000"},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "50", "basis": "BASE_PAY"}]}
			""";

	private static final Pattern CURRENCY = Pattern.compile("\"currency\":\\s*\"([^\"]*)\"");

	private IllustrativePayBooks() {
	}

	/**
	 * The currency a test pay book names, which the tests take as its market's currency: the
	 * market check itself is tested on its own ({@code PayBookContentTests}).
	 */
	static String currencyOf(String json) {
		Matcher matcher = CURRENCY.matcher(json);
		return matcher.find() ? matcher.group(1) : "ETB";
	}

	static ConfigContent content(String json) {
		return ConfigContent.parse(json);
	}

	static PayBook book(String json) {
		return PayBookContent.read(content(json), CURRENCIES, currencyOf(json), "test");
	}

	/** Evaluates a pay book directly, without a version store or calendar. */
	static PayResult evaluate(String json, PayFacts facts, boolean holiday) {
		PayBook book = book(json);
		return PayCalculator.evaluate(book, VERSION, facts, holiday, CURRENCIES.require(book.currency()),
				MAX_WORK_PERIOD, false);
	}

}

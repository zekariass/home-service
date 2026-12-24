package com.homeservice.api.ledger.payrules;

import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.CURRENCIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;

/**
 * The pay-book format: what the config type's validator accepts and refuses before a draft is
 * saved. Values are illustrative.
 */
class PayBookContentTests {

	static final String HEAD = "{\"currency\": \"ETB\", \"rounding\": {\"mode\": \"HALF_UP\", \"increment\": \"0.01\"}, ";

	@ParameterizedTest
	@ValueSource(strings = { IllustrativePayBooks.ETB_HOURLY, IllustrativePayBooks.ETB_MIXED,
			IllustrativePayBooks.ETB_COMMISSION, IllustrativePayBooks.UGX_HOURLY })
	void theIllustrativePayBooksAreValid(String json) {
		assertThat(problems(json)).isEmpty();
	}

	@Test
	void aValidPayBookIsReadInItsOrder() {
		PayBook book = IllustrativePayBooks.book(IllustrativePayBooks.ETB_HOURLY);

		assertThat(book.currency()).isEqualTo("ETB");
		assertThat(book.roundingMode()).isEqualTo(RoundingMode.HALF_UP);
		assertThat(book.roundingIncrement()).isEqualByComparingTo("0.01");
		assertThat(book.paidTime()).isEqualTo(new PayBook.PaidTime(Duration.ofMinutes(15), RoundingMode.UP));
		assertThat(book.rules()).extracting(PayBook.Rule::id)
			.containsExactly("senior-hourly", "standard-hourly", "public-holiday", "transport", "deep-clean-kit",
					"late-cancellation");
	}

	@Test
	void everyProblemIsReportedWithItsPointer() {
		String json = """
				{"currency": "ETB", "rounding": {"mode": "UNNECESSARY", "increment": "0.001"}, "colour": "red",
				 "rules": [
				   {"id": "Standard", "type": "HOURLY_RATE", "rate": "60.00", "typo": true},
				   {"id": "kit", "type": "ALLOWANCE", "amount": "25.005"},
				   {"id": "kit", "type": "ALLOWANCE", "amount": "5.00", "when": {}},
				   {"id": "share", "type": "LATE_CANCELLATION_SHARE", "percent": "150", "basis": "PRICE"},
				   {"id": "holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "0.5"},
				   {"id": "commission", "type": "COMMISSION_PERCENTAGE"},
				   {"id": "bonus", "type": "BONUS"},
				   {"id": "no-type"}]}
				""";

		assertThat(problems(json)).containsExactly("/colour: is not a known property",
				"/rounding/mode: must be one of CEILING, DOWN, FLOOR, HALF_DOWN, HALF_EVEN, HALF_UP, UP",
				"/rules/0/typo: is not a known property",
				"/rules/0/id: must be lower-case kebab case of at most 64 characters, for example standard-hourly",
				"/rules/1/amount: has more decimal places than ETB allows",
				"/rules/2/when: must have at least one condition; leave 'when' out to match every assignment",
				"/rules/3/percent: must be from 0 to 100",
				"/rules/3/basis: must be one of BASE_PAY, BASE_PAY_AND_ALLOWANCES",
				"/rules/4/multiplier: must be at least 1", "/rules/5/percent: is required",
				"/rules/6/type: must be one of ALLOWANCE, COMMISSION_PERCENTAGE, HOLIDAY_MULTIPLIER, HOURLY_RATE, "
						+ "LATE_CANCELLATION_SHARE, PER_JOB, SHIFT_RATE",
				"/rules/7/type: is required");
	}

	@Test
	void numbersMustBeDecimalStringsNotJsonNumbers() {
		assertThat(problems(HEAD + "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", \"amount\": 300}]}"))
			.containsExactly("/rules/0/amount: must be a non-negative decimal string, for example \"60.00\"");
		assertThat(problems(HEAD + "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", \"amount\": \"-3\"}]}"))
			.containsExactly("/rules/0/amount: must be a non-negative decimal string, for example \"60.00\"");
	}

	@Test
	void aRoundingIncrementFinerThanTheCurrencyIsRefused() {
		String json = "{\"currency\": \"UGX\", \"rounding\": {\"mode\": \"HALF_UP\", \"increment\": \"0.5\"}, "
				+ "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", \"amount\": \"500\"}]}";

		assertThat(problems(json)).containsExactly("/rounding/increment: must be a multiple of the minor unit of UGX");
	}

	@Test
	void anAmountMustFitTheCurrency() {
		String json = "{\"currency\": \"UGX\", \"rounding\": {\"mode\": \"HALF_UP\", \"increment\": \"1\"}, "
				+ "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", \"amount\": \"500.5\"}]}";

		assertThat(problems(json)).containsExactly("/rules/0/amount: has more decimal places than UGX allows");
		assertThat(problems(json.replace("500.5", "500.00"))).isEmpty();
	}

	@Test
	void anUnknownCurrencyIsRefused() {
		assertThat(problems(HEAD.replace("ETB", "XYZ") + "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", "
				+ "\"amount\": \"300.00\"}]}"))
			.containsExactly("/currency: XYZ is not a configured currency");
	}

	@Test
	void aPayBookNeedsABaseRule() {
		assertThat(problems(HEAD + "\"rules\": [{\"id\": \"transport\", \"type\": \"ALLOWANCE\", \"amount\": \"40.00\"}]}"))
			.containsExactly("/rules: must have at least one base pay rule (HOURLY_RATE, SHIFT_RATE, PER_JOB or "
					+ "COMMISSION_PERCENTAGE)");
		assertThat(problems(HEAD + "\"rules\": []}")).containsExactly("/rules: must be a list of at least one rule");
	}

	@Test
	void aRuleThatCanNeverApplyIsRefused() {
		String json = HEAD + """
				"rules": [
				  {"id": "any-job", "type": "PER_JOB", "amount": "300.00"},
				  {"id": "tv-mount", "type": "PER_JOB", "amount": "350.00", "when": {"jobTypes": ["handyman.tv-mount"]}},
				  {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"},
				  {"id": "fuel", "type": "ALLOWANCE", "amount": "10.00"}]}
				""";

		assertThat(problems(json)).containsExactly("/rules/1: rule 'tv-mount' can never apply: rule 'any-job' before "
				+ "it applies to every assignment, and only the first matching base pay rule applies");
	}

	@Test
	void paidTimeIsForHourlyPayBooksOnly() {
		assertThat(problems(HEAD + "\"paidTime\": {\"step\": \"PT15M\", \"mode\": \"UP\"}, "
				+ "\"rules\": [{\"id\": \"job\", \"type\": \"PER_JOB\", \"amount\": \"300.00\"}]}"))
			.containsExactly("/paidTime: is only allowed in a pay book with an HOURLY_RATE rule");
	}

	@ParameterizedTest
	@ValueSource(strings = { "PT30S", "PT0M", "PT25H", "PT15M30S", "15 minutes" })
	void aPaidTimeStepIsWholeMinutesUpToADay(String step) {
		String json = HEAD + "\"paidTime\": {\"step\": \"" + step + "\", \"mode\": \"UP\"}, "
				+ "\"rules\": [{\"id\": \"hourly\", \"type\": \"HOURLY_RATE\", \"rate\": \"60\"}]}";

		assertThat(problems(json)).singleElement().asString().startsWith("/paidTime/step: must be");
	}

	@Test
	void conditionsAreNonEmptyListsOfDistinctCodes() {
		String json = HEAD + """
				"rules": [
				  {"id": "a", "type": "PER_JOB", "amount": "1", "when": {"jobTypes": []}},
				  {"id": "b", "type": "PER_JOB", "amount": "1", "when": {"skills": ["cleaner", "cleaner"]}},
				  {"id": "c", "type": "PER_JOB", "amount": "1", "when": {"certificationLevels": [2]}},
				  {"id": "d", "type": "PER_JOB", "amount": "1", "when": {"zones": ["bole"]}}]}
				""";

		assertThat(problems(json)).containsExactly("/rules/0/when/jobTypes: must be a list of at least one code",
				"/rules/1/when/skills/1: 'cleaner' is listed twice",
				"/rules/2/when/certificationLevels/0: must be a code of 1 to 100 letters, digits, '.', '-', '_' or ':'",
				"/rules/3/when/zones: is not a known property");
	}

	@Test
	void ruleIdsAreUnique() {
		assertThat(problems(HEAD + """
				"rules": [
				  {"id": "job", "type": "PER_JOB", "amount": "300.00"},
				  {"id": "kit", "type": "ALLOWANCE", "amount": "25.00"},
				  {"id": "kit", "type": "ALLOWANCE", "amount": "5.00"}]}
				"""))
			.containsExactly("/rules/2/id: 'kit' is the ID of another rule; rule IDs must be unique");
	}

	@Test
	void theConfigTypeRefusesAnInvalidDraftAndRequiresApproval() {
		var type = PayBookConfig.type(CURRENCIES, () -> "ETB");

		assertThat(type.name()).isEqualTo("ledger.pay-book");
		assertThat(type.publishApproval())
			.isEqualTo(com.homeservice.api.administration.versioning.ConfigType.PublishApproval.REQUIRED);
		type.validate(IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> type.validate(ConfigContent.parse(HEAD + "\"rules\": []}")));
	}

	@Test
	void readingAnInvalidPayBookForEvaluationThrowsWithItsProblems() {
		assertThatExceptionOfType(InvalidPayBookException.class)
			.isThrownBy(() -> PayBookContent.read(ConfigContent.parse(HEAD + "\"rules\": []}"), CURRENCIES, "ETB",
					"ledger.pay-book/standard/1"))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/rules: must be a list of at least one rule"))
			.withMessageStartingWith("Pay book ledger.pay-book/standard/1 cannot be evaluated");
	}

	@Test
	void aFixedAmountMustBeAMultipleOfTheRoundingIncrement() {
		// Illustrative: pay rounded to whole 5 birr.
		String json = """
				{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "5"},
				 "rules": [
				   {"id": "shift", "type": "SHIFT_RATE", "amount": "452.00", "when": {"jobTypes": ["placement.live-out"]}},
				   {"id": "job", "type": "PER_JOB", "amount": "300.00"},
				   {"id": "transport", "type": "ALLOWANCE", "amount": "12.50"}]}
				""";

		assertThat(problems(json)).containsExactly("/rules/0/amount: must be a multiple of the rounding increment 5",
				"/rules/2/amount: must be a multiple of the rounding increment 5");
		assertThat(problems(json.replace("452.00", "455").replace("12.50", "15.00"))).isEmpty();
	}

	@Test
	void aPayBookMustPayInItsMarketsCurrency() {
		assertThat(PayBookContent.problems(IllustrativePayBooks.content(IllustrativePayBooks.UGX_HOURLY), CURRENCIES,
				"ETB"))
			.containsExactly("/currency: must be ETB, the currency of the market");
		assertThat(PayBookContent.problems(IllustrativePayBooks.content(IllustrativePayBooks.UGX_HOURLY), CURRENCIES,
				"UGX"))
			.isEmpty();
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> PayBookConfig.type(CURRENCIES, () -> "ETB")
				.validate(IllustrativePayBooks.content(IllustrativePayBooks.UGX_HOURLY)));
	}

	@Test
	void aPayBookIsRefusedWhenTheMarketsCurrencyCannotBeConfirmed() {
		assertThat(PayBookContent.problems(IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), CURRENCIES,
				null))
			.containsExactly("/currency: market currency not available (market not active)");
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> PayBookConfig.type(CURRENCIES, () -> null)
				.validate(IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY)));
	}

	/** The problems of a pay book in a market whose currency is the pay book's own. */
	static List<String> problems(String json) {
		return PayBookContent.problems(ConfigContent.parse(json), CURRENCIES, IllustrativePayBooks.currencyOf(json));
	}

}

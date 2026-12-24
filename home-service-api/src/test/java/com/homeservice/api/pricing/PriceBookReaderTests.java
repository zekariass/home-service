package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PriceBookJson.base;
import static com.homeservice.api.pricing.PriceBookJson.book;
import static com.homeservice.api.pricing.PriceBookJson.problems;
import static com.homeservice.api.pricing.PriceBookJson.problemsInMarketOf;
import static com.homeservice.api.pricing.PriceBookJson.rounding;
import static com.homeservice.api.pricing.PriceBookJson.rule;
import static com.homeservice.api.pricing.PriceBookJson.tax;
import static com.homeservice.api.pricing.PriceBookJson.testCase;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The price book format and its checks ({@link PriceBookReader}): there are no defaults, amounts
 * fit the currency, the rules are listed in evaluation order, and test cases can be priced. All
 * values are illustrative (Design §5.2).
 */
class PriceBookReaderTests {

	static final String ROUNDING = rounding("1", "HALF_UP", "HALF_UP");

	static String valid() {
		return book("ETB", Map.of("bedrooms", "COUNT"), List.of(base("visit", "500.00"),
				rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"150.00\""), ROUNDING,
				tax("vat", "15", false, "HALF_UP")),
				List.of(testCase("two-bedrooms", "regular", "{\"bedrooms\": 2}", "920.00")));
	}

	@Test
	void aCompleteBookHasNoProblems() {
		assertThat(problems(valid())).isEmpty();
		assertThat(problemsInMarketOf(valid(), "ETB")).isEmpty();
	}

	@Test
	void theCurrencyMustBeConfiguredAndTheMarketsOwn() {
		assertThat(problems(valid().replace("\"ETB\"", "\"USD\""))).contains("/currency: USD is not a configured currency");
		assertThat(problemsInMarketOf(valid(), "UGX")).containsExactly("/currency: must be the market's currency, UGX, "
				+ "not ETB");
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "ETB, 500.005", "UGX, 85000.5" })
	void anAmountMustFitTheCurrencysDecimals(String currency, String amount) {
		String json = book(currency, Map.of(), List.of(base("visit", amount), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/0/amount: " + amount + " has more decimal places than "
				+ currency + " allows (" + (currency.equals("ETB") ? 2 : 0) + ")");
	}

	@Test
	void aRoundingIncrementMustBeAWholeNumberOfMinorUnits() {
		String json = book("UGX", Map.of(), List.of(base("visit", "85000"), rounding("0.5", "HALF_UP", "HALF_UP")));

		assertThat(problems(json)).containsExactly("/rules/1/increment: 0.5 is finer than the minor unit of UGX");
	}

	@Test
	void thereIsNoDefaultRounding() {
		assertThat(problems(book("ETB", Map.of(), List.of(base("visit", "500.00")))))
			.containsExactly("/rules: must have exactly one ROUNDING rule, the market's customer-facing rounding");
		assertThat(problems(book("ETB", Map.of(), List.of(base("visit", "500.00"),
				rule("ROUNDING", "rounding", "\"increment\": \"1\", \"mode\": \"HALF_UP\"")))))
			.containsExactly("/rules/1/lineMode: must be one of [CEILING, DOWN, FLOOR, HALF_DOWN, HALF_EVEN, HALF_UP, UP]");
		assertThat(problems(book("ETB", Map.of(), List.of(base("visit", "500.00"), rounding("1", "UNNECESSARY", "HALF_UP")))))
			.containsExactly("/rules/1/mode: must be one of [CEILING, DOWN, FLOOR, HALF_DOWN, HALF_EVEN, HALF_UP, UP]");
	}

	@Test
	void aTaxStatesWhetherItIsIncludedAndHowItRounds() {
		String json = book("ETB", Map.of(),
				List.of(base("visit", "500.00"), ROUNDING, rule("TAX", "vat", "\"rate\": \"15\"")));

		assertThat(problems(json)).containsExactly(
				"/rules/2/inclusive: must be true (the price includes the tax) or false (the tax is added)",
				"/rules/2/mode: must be one of [CEILING, DOWN, FLOOR, HALF_DOWN, HALF_EVEN, HALF_UP, UP]");
	}

	@Test
	void atMostOneTaxIsIncludedInThePrices() {
		String one = book("ETB", Map.of(), List.of(base("visit", "500.00"), ROUNDING, tax("vat", "15", true, "HALF_UP")));
		String two = book("ETB", Map.of(), List.of(base("visit", "500.00"), ROUNDING, tax("vat", "15", true, "HALF_UP"),
				tax("levy", "2", true, "HALF_UP")));

		assertThat(problems(one)).isEmpty();
		assertThat(problems(two))
			.containsExactly("/rules/3/inclusive: a price book may include at most one tax in its prices");
	}

	@Test
	void inclusiveAndExclusiveTaxesCannotBeMixed() {
		String json = book("ETB", Map.of(), List.of(base("visit", "500.00"), ROUNDING, tax("vat", "15", true, "HALF_UP"),
				tax("levy", "2", false, "HALF_UP")));

		assertThat(problems(json)).containsExactly(
				"/rules/3/inclusive: every tax of a price book must be inclusive, or every tax exclusive");
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "SURCHARGE, 0, must be greater than 0 up to 100", "SURCHARGE, 100.5, must be greater than 0 up to 100",
			"DISCOUNT, 101, must be greater than 0 up to 100",
			"DISCOUNT, 12.34567, 'must be a percentage as a decimal string, for example \"15\" or \"7.5\", with at most 4 decimal places'" })
	void percentagesAreBounded(String type, String percent, String problem) {
		String json = book("ETB", Map.of(),
				List.of(base("visit", "500.00"), rule(type, "adjustment", "\"percent\": \"" + percent + "\""), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/1/percent: " + problem);
	}

	@Test
	void anAdjustmentHasAPercentageOrAnAmountButNotBoth() {
		String json = book("ETB", Map.of(), List.of(base("visit", "500.00"),
				rule("DISCOUNT", "both", "\"percent\": \"10\", \"amount\": \"5.00\""), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/1: a DISCOUNT has either a percent or an amount");
	}

	@Test
	void rulesAreListedInEvaluationOrder() {
		String json = book("ETB", Map.of(),
				List.of(base("visit", "500.00"), rule("DISCOUNT", "weekly", "\"percent\": \"10\""),
						rule("MINIMUM", "minimum", "\"amount\": \"600.00\""), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/2: rules must be listed in evaluation order (BASE, PER_UNIT, "
				+ "TIERED, MINIMUM, SURCHARGE, DISCOUNT, ROUNDING, TAX): MINIMUM cannot follow DISCOUNT");
	}

	@Test
	void ruleCodesAreUniqueAndPropertiesKnown() {
		String json = book("ETB", Map.of(), List.of(base("visit", "500.00"),
				rule("BASE", "visit", "\"amount\": \"10.00\", \"formula\": \"rooms * 2\""), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/1/formula: is not a property here",
				"/rules/1/code: repeats rule code 'visit'");
	}

	@Test
	void aRuleReadsOnlyDeclaredDimensionsOfTheRightKind() {
		String json = book("ETB", Map.of("has_pets", "FLAG"), List.of(
				rule("PER_UNIT", "rooms", "\"dimension\": \"rooms\", \"rate\": \"10.00\""),
				rule("PER_UNIT", "pets", "\"dimension\": \"has_pets\", \"rate\": \"10.00\""), ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/0/dimension: 'rooms' is not one of the price book's dimensions",
				"/rules/1/dimension: dimension 'has_pets' is a FLAG; this rule needs a [COUNT, CODES]");
	}

	@Test
	void tiersAscendAndTheLastIsOpenEnded() {
		String json = book("ETB", Map.of("hours", "COUNT"), List.of(rule("TIERED", "hours",
				"\"dimension\": \"hours\", \"mode\": \"FLAT\", \"tiers\": [{\"upTo\": 4, \"amount\": \"1.00\"}, "
						+ "{\"upTo\": 3, \"amount\": \"2.00\"}, {\"upTo\": 9, \"amount\": \"3.00\"}]"),
				ROUNDING));

		assertThat(problems(json)).containsExactly(
				"/rules/0/tiers/1/upTo: must be a whole number greater than 4 (the previous tier's upTo)",
				"/rules/0/tiers/2/upTo: the last tier has no upTo, so that every count is covered");
	}

	@Test
	void aConditionTestsADimensionTheWayItsKindAllows() {
		String json = book("ETB", Map.of("has_pets", "FLAG", "bedrooms", "COUNT"), List.of(
				rule("BASE", "pets", "\"amount\": \"10.00\", \"when\": {\"dimensions\": [{\"dimension\": \"has_pets\", "
						+ "\"in\": [\"yes\"]}]}"),
				rule("BASE", "big", "\"amount\": \"10.00\", \"when\": {\"variants\": [\"express\"], \"dimensions\": "
						+ "[{\"dimension\": \"bedrooms\", \"atLeast\": 5, \"atMost\": 2}]}"),
				ROUNDING));

		assertThat(problems(json)).containsExactly(
				"/rules/0/when/dimensions/0: dimension 'has_pets' is a FLAG; test it with equals (true or false)",
				"/rules/1/when/variants/0: 'express' is not one of the price book's variants",
				"/rules/1/when/dimensions/0: atLeast must not be greater than atMost");
	}

	@Test
	void aBookNeedsACharge() {
		assertThat(problems(book("ETB", Map.of(), List.of(rule("MINIMUM", "minimum", "\"amount\": \"5.00\""), ROUNDING))))
			.containsExactly("/rules: must have at least one BASE, PER_UNIT or TIERED rule");
	}

	@Test
	void aBookNeedsTestCases() {
		assertThat(problems(book("ETB", Map.of(), List.of(base("visit", "500.00"), ROUNDING), List.of())))
			.containsExactly("/testCases: must list 1 to 100 price test cases, each a sample input with its expected price");
	}

	@Test
	void aTestCaseUsesTheBooksVariantsDimensionsAndRules() {
		String json = book("ETB", Map.of("bedrooms", "COUNT"), List.of(base("visit", "500.00"), ROUNDING), List.of(
				testCase("unknown-variant", "express", "{}", "500.00"),
				testCase("wrong-kind", "regular", "{\"bedrooms\": \"three\"}", "500.00"),
				testCase("undeclared", "regular", "{\"rooms\": 3}", "500.00"),
				"{\"name\": \"lines\", \"input\": {\"variant\": \"regular\"}, \"expected\": {\"total\": \"500.00\", "
						+ "\"lines\": [{\"rule\": \"vat\", \"amount\": \"-1.00\"}]}}"));

		assertThat(problems(json)).containsExactly(
				"/testCases/0/input/variant: 'express' is not one of the price book's variants",
				"/testCases/1/input/dimensions/bedrooms: must be a COUNT value (a whole number)",
				"/testCases/2/input/dimensions/rooms: 'rooms' is not one of the price book's dimensions",
				"/testCases/3/expected/lines/0/rule: 'vat' is not a rule of the price book");
	}

	@Test
	void aTestCaseThatCannotBePricedIsAProblem() {
		String json = book("ETB", Map.of("bedrooms", "COUNT"),
				List.of(rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"999999999.00\""), ROUNDING),
				List.of(testCase("huge", "regular", "{\"bedrooms\": 9000000000}", "1.00")));

		assertThat(problems(json)).containsExactly(
				"/testCases/0: cannot be priced: The price exceeds the largest amount that can be stored");
	}

	@Test
	void aTestCaseWhoseExpectedPriceDiffersIsNotAFormatProblem() {
		// A maker may save a draft whose prices changed; publishing checks the expectations.
		assertThat(problems(valid().replace("920.00", "1.00"))).isEmpty();
	}

	@Test
	void storedContentIsReadWithoutPricingItsTestCases() {
		String json = book("ETB", Map.of("bedrooms", "COUNT"),
				List.of(rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"999999999.00\""), ROUNDING),
				List.of(testCase("huge", "regular", "{\"bedrooms\": 9000000000}", "1.00")));

		PriceBook book = PriceBookReader.require(PriceBookJson.tree(json), PriceBookJson.CURRENCIES,
				new ConfigVersionRef("pricing.price-book", "stored", 1));

		assertThat(book.testCases()).hasSize(1);
		assertThat(problems(json)).hasSize(1);
	}

	static String labelled(String labels) {
		return book("ETB", Map.of(), List.of("{\"type\": \"BASE\", \"code\": \"visit\", \"labels\": " + labels
				+ ", \"amount\": \"5.00\"}", ROUNDING));
	}

	@Test
	void labelsFollowTheCataloguesLanguageRule() {
		assertThat(problems(labelled("{\"en\": \"Visit\", \"am\": \"ጉብኝት\"}"))).isEmpty();
		assertThat(problems(labelled("{\"am\": \"ጉብኝት\"}")))
			.containsExactly("/rules/0/labels: must give the text in English (\"en\")");
		assertThat(problems(labelled("{\"en\": \"Visit\", \"fr-CA\": \"Visite\"}"))).containsExactly(
				"/rules/0/labels/fr-CA: must be a language code of two or three lower-case letters, without a region, "
						+ "for example \"am\"");
		assertThat(problems(labelled("{\"en\": \"Visit\", \"EN\": \"Visit\"}"))).hasSize(1);
	}

	@Test
	void inAMarketLabelsUseOnlyItsLanguages() {
		String swahili = labelled("{\"en\": \"Visit\", \"sw\": \"Ziara\"}");

		assertThat(problems(swahili)).isEmpty();
		assertThat(problemsInMarketOf(swahili, "ETB", Set.of("en", "am")))
			.containsExactly("/rules/0/labels/sw: is not a language of the market");
		assertThat(problemsInMarketOf(swahili, "ETB", Set.of("en", "sw"))).isEmpty();
	}

	@Test
	void labelsAreRequired() {
		String json = book("ETB", Map.of(), List.of("{\"type\": \"BASE\", \"code\": \"visit\", \"amount\": \"5.00\"}",
				ROUNDING));

		assertThat(problems(json)).containsExactly("/rules/0/labels: must give the line's text in 1 to 10 languages, "
				+ "for example {\"en\": \"...\", \"am\": \"...\"}");
	}

}

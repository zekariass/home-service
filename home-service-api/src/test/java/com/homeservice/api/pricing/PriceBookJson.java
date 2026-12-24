package com.homeservice.api.pricing;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import tools.jackson.databind.JsonNode;

/**
 * Builds price book content for tests. Every amount, percentage and rounding rule in a test is
 * <b>illustrative</b> (Design §5.2): sample values to exercise the engine, not prices.
 */
final class PriceBookJson {

	static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	/** The configured currencies of the seeded markets, without a database. */
	static final CurrencyDefinitions CURRENCIES = code -> Optional
		.ofNullable(Map.of("ETB", ETB, "UGX", UGX).get(code));

	static final PriceBookVersion UNSAVED = new PriceBookVersion(
			new ConfigVersionRef("pricing.price-book", "test-service", 1), "0".repeat(64));

	private PriceBookJson() {
	}

	/** One rule: its type, code, an English label and the type's own properties. */
	static String rule(String type, String code, String properties) {
		return "{\"type\": \"" + type + "\", \"code\": \"" + code + "\", \"labels\": {\"en\": \"Illustrative " + code
				+ "\"}" + (properties.isBlank() ? "" : ", " + properties) + "}";
	}

	static String base(String code, String amount) {
		return rule("BASE", code, "\"amount\": \"" + amount + "\"");
	}

	static String rounding(String increment, String mode, String lineMode) {
		return rule("ROUNDING", "rounding",
				"\"increment\": \"" + increment + "\", \"mode\": \"" + mode + "\", \"lineMode\": \"" + lineMode + "\"");
	}

	static String tax(String code, String rate, boolean inclusive, String mode) {
		return rule("TAX", code,
				"\"rate\": \"" + rate + "\", \"inclusive\": " + inclusive + ", \"mode\": \"" + mode + "\"");
	}

	/** A test case checking the total only. */
	static String testCase(String name, String variant, String dimensions, String total) {
		return "{\"name\": \"" + name + "\", \"input\": {\"variant\": \"" + variant + "\", \"dimensions\": " + dimensions
				+ "}, \"expected\": {\"total\": \"" + total + "\"}}";
	}

	/** A test case that only proves the input can be priced (its expectation is not checked here). */
	static String smokeTest() {
		return testCase("smoke", "regular", "{}", "0");
	}

	/**
	 * A whole price book with variants {@code regular} and {@code deep} and the given dimensions,
	 * rules and test cases.
	 */
	static String book(String currency, Map<String, String> dimensions, List<String> rules, List<String> testCases) {
		String dimensionJson = dimensions.entrySet()
			.stream()
			.map(entry -> "\"" + entry.getKey() + "\": \"" + entry.getValue() + "\"")
			.collect(Collectors.joining(", ", "{", "}"));
		return "{\"currency\": \"" + currency + "\", \"variants\": [\"regular\", \"deep\"], \"dimensions\": "
				+ dimensionJson + ", \"rules\": [" + String.join(", ", rules) + "], \"testCases\": ["
				+ String.join(", ", testCases) + "]}";
	}

	static String book(String currency, Map<String, String> dimensions, List<String> rules) {
		return book(currency, dimensions, rules, List.of(smokeTest()));
	}

	static JsonNode tree(String json) {
		return ConfigContent.parse(json).tree();
	}

	/** The problems the validator finds, outside any market. */
	static List<String> problems(String json) {
		return PriceBookReader.problems(tree(json), PriceBookReader.MarketRules.withoutMarket(CURRENCIES));
	}

	/** The problems the validator finds in a market with this currency, in English and Amharic. */
	static List<String> problemsInMarketOf(String json, String marketCurrency) {
		return problemsInMarketOf(json, marketCurrency, Set.of("en", "am"));
	}

	/** The problems the validator finds in a market with this currency and these languages. */
	static List<String> problemsInMarketOf(String json, String marketCurrency, Set<String> languages) {
		return PriceBookReader.problems(tree(json), new PriceBookReader.MarketRules(CURRENCIES,
				() -> Optional.of(marketCurrency), () -> Optional.of(languages)));
	}

	/** A valid book. */
	static PriceBook read(String json) {
		PriceBookReader.Result result = PriceBookReader.read(tree(json),
				PriceBookReader.MarketRules.withoutMarket(CURRENCIES));
		if (result.book() == null) {
			throw new AssertionError("Invalid illustrative price book: " + result.problems());
		}
		return result.book();
	}

	static PriceQuote price(String json, PriceInput input) {
		return PriceCalculator.calculate(read(json), UNSAVED, "test-service", input);
	}

	static PriceInput input(String variant, Map<String, DimensionValue> dimensions, PriceCondition... conditions) {
		return new PriceInput(variant, new PricingDimensions(dimensions), Set.of(conditions));
	}

	static PriceInput regular(Map<String, DimensionValue> dimensions, PriceCondition... conditions) {
		return input("regular", dimensions, conditions);
	}

	static DimensionValue count(long value) {
		return new DimensionValue.Count(value);
	}

	static DimensionValue code(String value) {
		return new DimensionValue.Code(value);
	}

	static DimensionValue flag(boolean value) {
		return new DimensionValue.Flag(value);
	}

	static DimensionValue codes(String... values) {
		return new DimensionValue.Codes(List.of(values));
	}

}

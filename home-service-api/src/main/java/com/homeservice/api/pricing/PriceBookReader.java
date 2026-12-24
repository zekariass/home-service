package com.homeservice.api.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;

import tools.jackson.databind.JsonNode;

/**
 * Reads and checks the content of a price book version (config type {@code pricing.price-book},
 * format {@value #SCHEMA_VERSION}). Internal to the pricing module.
 * <p>
 * <b>Format.</b> A JSON object:
 *
 * <pre>{@code
 * {
 *   "currency": "ETB",
 *   "variants": ["regular", "deep"],
 *   "dimensions": { "bedrooms": "COUNT", "extras": "CODES", "has_pets": "FLAG" },
 *   "rules": [
 *     { "type": "BASE", "code": "visit", "labels": { "en": "Visit", "am": "..." }, "amount": "500.00",
 *       "when": { "variants": ["regular"] } },
 *     { "type": "PER_UNIT", "code": "bedrooms", "labels": {...}, "dimension": "bedrooms", "rate": "150.00" },
 *     { "type": "TIERED", "code": "size", "labels": {...}, "dimension": "bedrooms", "mode": "FLAT",
 *       "tiers": [ { "upTo": 2, "amount": "800.00" }, { "amount": "1200.00" } ] },
 *     { "type": "MINIMUM", "code": "minimum", "labels": {...}, "amount": "600.00" },
 *     { "type": "SURCHARGE", "code": "holiday", "labels": {...}, "percent": "25",
 *       "when": { "conditions": ["PUBLIC_HOLIDAY"] } },
 *     { "type": "DISCOUNT", "code": "no-pets", "labels": {...}, "amount": "50.00",
 *       "when": { "dimensions": [ { "dimension": "has_pets", "equals": false } ] } },
 *     { "type": "ROUNDING", "code": "rounding", "labels": {...}, "increment": "1", "mode": "HALF_UP",
 *       "lineMode": "HALF_UP" },
 *     { "type": "TAX", "code": "vat", "labels": {...}, "rate": "15", "inclusive": false, "mode": "HALF_UP" }
 *   ],
 *   "testCases": [
 *     { "name": "two-bedrooms", "input": { "variant": "regular", "dimensions": { "bedrooms": 2 } },
 *       "expected": { "total": "1150.00" } }
 *   ]
 * }
 * }</pre>
 *
 * <ul>
 * <li>{@code currency}: an ISO 4217 code that is configured and, where the check runs in an
 * active market, that market's currency. Every amount is a decimal string in it, with no more
 * decimal places than the currency has (no ETB 10.005, no UGX 0.5).</li>
 * <li>{@code variants}: the variant codes the book prices; a request for another is refused.</li>
 * <li>{@code dimensions}: every dimension a rule or test case reads, with its kind
 * ({@code COUNT}, {@code CODE}, {@code FLAG}, {@code CODES}). Dimension keys are those of the
 * service's form; the pricing module checks them against the form when the book is published.</li>
 * <li>{@code rules}: grouped in {@link PriceRuleType} order, which is the evaluation order.
 * Exactly one {@code ROUNDING} rule; at least one charge ({@code BASE}, {@code PER_UNIT} or
 * {@code TIERED}). Every rule has a code (lower-case words joined by hyphens, unique) and labels
 * by language code, following the catalogue's rule: English ({@code en}) is required, codes are
 * two or three lower-case letters without a region, and in a market (active or being set up) only its languages
 * may be used. Taxes are all exclusive or all inclusive, and at most one is inclusive.
 * {@code when} narrows a charge, minimum, surcharge or discount to some
 * variants, conditions ({@link PriceCondition}) and dimension tests ({@code equals}, {@code in},
 * {@code includes}, {@code atLeast}, {@code atMost}); every part must hold.</li>
 * <li>{@code testCases}: at least one; a sample input and its expected total, optionally its
 * expected lines (Design §5.6). A test case's input must be priceable by the book; whether its
 * expected price is met is checked by the test run before the version is sent for approval and
 * approved ({@link PricingAdministration}), not here, so a maker can save a draft whose prices
 * changed.</li>
 * </ul>
 * <b>Bounds.</b> Percentages have at most 4 decimal places and lie in (0, 100] for surcharges and
 * discounts and [0, 100] for taxes; amounts have at most 15 integer digits. These are technical
 * bounds against typos and overflow, not business values.
 * <p>
 * There are no defaults: every amount, percentage, rounding mode and increment comes from the
 * content, and a missing one is a problem.
 */
final class PriceBookReader {

	/** The content format this code reads. */
	static final int SCHEMA_VERSION = 1;

	static final int MAX_RULES = 100;

	static final int MAX_TIERS = 50;

	static final int MAX_TEST_CASES = 100;

	static final int MAX_VARIANTS = 50;

	static final int MAX_DIMENSIONS = 50;

	static final int MAX_LANGUAGES = 10;

	static final int MAX_LABEL_LENGTH = 200;

	private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	private static final int MAX_CODE_LENGTH = 60;

	/** Dimension keys and their codes, as in the form definition format. */
	private static final Pattern DIMENSION_ID = Pattern.compile("[a-z][a-z0-9_]{0,39}");

	/** A platform language code, as in the catalogue: two or three lower-case letters, no region. */
	private static final Pattern LANGUAGE_CODE = Pattern.compile("[a-z]{2,3}");

	/** The language every label must have, as in the catalogue. */
	static final String REQUIRED_LANGUAGE = "en";

	private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

	private static final Pattern AMOUNT = Pattern.compile("\\d{1,15}(\\.\\d{1,4})?");

	private static final Pattern SIGNED_AMOUNT = Pattern.compile("-?\\d{1,15}(\\.\\d{1,4})?");

	private static final Pattern PERCENT = Pattern.compile("\\d{1,3}(\\.\\d{1,4})?");

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/** The rounding modes a price book may name; {@code UNNECESSARY} is not a rounding rule. */
	private static final Set<String> ROUNDING_MODES = Set.of("UP", "DOWN", "CEILING", "FLOOR", "HALF_UP",
			"HALF_DOWN", "HALF_EVEN");

	private static final Set<String> ROOT_PROPERTIES = Set.of("currency", "variants", "dimensions", "rules",
			"testCases");

	private static final Set<String> COMMON_RULE_PROPERTIES = Set.of("type", "code", "labels");

	private static final Map<PriceRuleType, Set<String>> RULE_PROPERTIES = Map.of(PriceRuleType.BASE,
			Set.of("amount", "when"), PriceRuleType.PER_UNIT, Set.of("dimension", "rate", "when"),
			PriceRuleType.TIERED, Set.of("dimension", "mode", "tiers", "when"), PriceRuleType.MINIMUM,
			Set.of("amount", "when"), PriceRuleType.SURCHARGE, Set.of("percent", "amount", "when"),
			PriceRuleType.DISCOUNT, Set.of("percent", "amount", "when"), PriceRuleType.ROUNDING,
			Set.of("increment", "mode", "lineMode"), PriceRuleType.TAX, Set.of("rate", "inclusive", "mode"));

	/**
	 * What the reader knows about currencies and the market.
	 *
	 * @param currencies the configured currencies
	 * @param marketCurrency the current market's currency, if it is known where the check runs
	 * @param marketLanguages the codes of the current market's languages, if it is known where the
	 * check runs
	 */
	record MarketRules(CurrencyDefinitions currencies, Supplier<Optional<String>> marketCurrency,
			Supplier<Optional<Set<String>>> marketLanguages) {

		MarketRules {
			Objects.requireNonNull(currencies, "currencies");
			Objects.requireNonNull(marketCurrency, "marketCurrency");
			Objects.requireNonNull(marketLanguages, "marketLanguages");
		}

		/** The configured currencies, without a market. */
		static MarketRules withoutMarket(CurrencyDefinitions currencies) {
			return new MarketRules(currencies, Optional::empty, Optional::empty);
		}

	}

	/** The result of reading: a price book, or every problem found. */
	record Result(@Nullable PriceBook book, List<String> problems) {

		Result {
			problems = List.copyOf(problems);
		}

	}

	private final MarketRules rules;

	private final List<String> problems = new ArrayList<>();

	private @Nullable CurrencyDefinition currency;

	private Set<String> variants = Set.of();

	private Map<String, DimensionSpec.Kind> dimensions = Map.of();

	private Set<String> ruleCodes = Set.of();

	private PriceBookReader(MarketRules rules) {
		this.rules = rules;
	}

	/** Every problem in {@code content}, including test cases that cannot be priced. */
	static List<String> problems(JsonNode content, MarketRules rules) {
		return read(content, rules).problems();
	}

	/**
	 * Reads content, with every problem found, including test cases that cannot be priced: the
	 * check for content being saved.
	 */
	static Result read(JsonNode content, MarketRules rules) {
		PriceBookReader reader = new PriceBookReader(Objects.requireNonNull(rules, "rules"));
		PriceBook book = reader.readBook(content);
		if (book != null && reader.problems.isEmpty()) {
			reader.checkTestCasesCanBePriced(book);
		}
		return reader.result(book);
	}

	/**
	 * Reads a stored version's content for evaluation. Unlike {@link #read}, it neither prices the
	 * test cases (that was done when the content was saved, and the test run does it again before
	 * approval) nor checks the market's currency and languages, so pricing with a stored version
	 * stays cheap and never depends on its test cases.
	 * @throws IllegalStateException if it has problems: a stored version passed the same checks
	 * when it was saved, so this means the content or the configured currencies changed
	 */
	static PriceBook require(JsonNode content, CurrencyDefinitions currencies, ConfigVersionRef ref) {
		PriceBookReader reader = new PriceBookReader(MarketRules.withoutMarket(currencies));
		Result result = reader.result(reader.readBook(content));
		if (result.book() == null) {
			throw new IllegalStateException("Price book " + ref + " cannot be read: " + result.problems());
		}
		return result.book();
	}

	private Result result(@Nullable PriceBook book) {
		return problems.isEmpty() ? new Result(book, List.of()) : new Result(null, problems);
	}

	private @Nullable PriceBook readBook(JsonNode root) {
		if (!root.isObject()) {
			problems.add("/: must be an object");
			return null;
		}
		unknownProperties(root, "", ROOT_PROPERTIES);
		this.currency = readCurrency(root.get("currency"));
		this.variants = readVariants(root.get("variants"));
		this.dimensions = readDimensions(root.get("dimensions"));
		List<PriceBook.Rule> ruleList = readRules(root.get("rules"));
		List<PriceBook.TestCase> testCases = readTestCases(root.get("testCases"));
		if (!problems.isEmpty() || currency == null) {
			return null;
		}
		return new PriceBook(currency, variants, dimensions, ruleList, testCases);
	}

	private void checkTestCasesCanBePriced(PriceBook book) {
		PriceBookVersion unsaved = new PriceBookVersion(new ConfigVersionRef("pricing.price-book", "unsaved", 1), "");
		for (int i = 0; i < book.testCases().size(); i++) {
			try {
				PriceCalculator.calculate(book, unsaved, "unsaved", book.testCases().get(i).input());
			}
			catch (InvalidPriceInputException ex) {
				problems.add("/testCases/" + i + ": cannot be priced: " + ex.getMessage());
			}
		}
	}

	// --- Currency, variants, dimensions ---

	private @Nullable CurrencyDefinition readCurrency(@Nullable JsonNode node) {
		if (node == null || !node.isString() || !CURRENCY.matcher(node.stringValue()).matches()) {
			problems.add("/currency: must be an ISO 4217 code, for example \"ETB\"");
			return null;
		}
		String code = node.stringValue();
		Optional<CurrencyDefinition> definition = rules.currencies().find(code);
		if (definition.isEmpty()) {
			problems.add("/currency: " + code + " is not a configured currency");
			return null;
		}
		Optional<String> market = rules.marketCurrency().get();
		if (market.isPresent() && !market.get().equals(code)) {
			problems.add("/currency: must be the market's currency, " + market.get() + ", not " + code);
		}
		return definition.get();
	}

	private Set<String> readVariants(@Nullable JsonNode node) {
		if (node == null || !node.isArray() || node.isEmpty() || node.size() > MAX_VARIANTS) {
			problems.add("/variants: must list 1 to " + MAX_VARIANTS + " variant codes");
			return Set.of();
		}
		Set<String> codes = new LinkedHashSet<>();
		for (int i = 0; i < node.size(); i++) {
			String code = code(node.get(i), "/variants/" + i);
			if (code != null && !codes.add(code)) {
				problems.add("/variants/" + i + ": repeats variant '" + code + "'");
			}
		}
		return codes;
	}

	private Map<String, DimensionSpec.Kind> readDimensions(@Nullable JsonNode node) {
		if (node == null) {
			return Map.of();
		}
		if (!node.isObject() || node.size() > MAX_DIMENSIONS) {
			problems.add("/dimensions: must be an object of at most " + MAX_DIMENSIONS
					+ " dimension keys and their kinds");
			return Map.of();
		}
		Map<String, DimensionSpec.Kind> kinds = new HashMap<>();
		for (String key : node.propertyNames()) {
			String at = "/dimensions/" + key;
			if (!DIMENSION_ID.matcher(key).matches()) {
				problems.add(at + ": a dimension key is lower-case letters, digits and underscores, starting with "
						+ "a letter");
				continue;
			}
			DimensionSpec.Kind kind = enumValue(node.get(key), DimensionSpec.Kind.class, at);
			if (kind != null) {
				kinds.put(key, kind);
			}
		}
		return kinds;
	}

	// --- Rules ---

	private List<PriceBook.Rule> readRules(@Nullable JsonNode node) {
		if (node == null || !node.isArray() || node.isEmpty() || node.size() > MAX_RULES) {
			problems.add("/rules: must list 1 to " + MAX_RULES + " rules");
			return List.of();
		}
		List<PriceBook.Rule> list = new ArrayList<>();
		Set<String> codes = new HashSet<>();
		PriceRuleType previous = null;
		int roundingRules = 0;
		int charges = 0;
		Boolean inclusiveTax = null;
		int inclusiveTaxes = 0;
		for (int i = 0; i < node.size(); i++) {
			String at = "/rules/" + i;
			JsonNode ruleNode = node.get(i);
			if (!ruleNode.isObject()) {
				problems.add(at + ": must be an object");
				continue;
			}
			PriceRuleType type = enumValue(ruleNode.get("type"), PriceRuleType.class, at + "/type");
			if (type == null) {
				continue;
			}
			if (previous != null && type.ordinal() < previous.ordinal()) {
				problems.add(at + ": rules must be listed in evaluation order (BASE, PER_UNIT, TIERED, MINIMUM, "
						+ "SURCHARGE, DISCOUNT, ROUNDING, TAX): " + type + " cannot follow " + previous);
			}
			previous = type;
			Set<String> allowed = new HashSet<>(COMMON_RULE_PROPERTIES);
			allowed.addAll(RULE_PROPERTIES.get(type));
			unknownProperties(ruleNode, at, allowed);
			String code = code(ruleNode.get("code"), at + "/code");
			if (code != null && !codes.add(code)) {
				problems.add(at + "/code: repeats rule code '" + code + "'");
			}
			Map<String, String> labels = labels(ruleNode.get("labels"), at + "/labels");
			PriceBook.Rule rule = switch (type) {
				case BASE -> {
					charges++;
					Money amount = positiveAmount(ruleNode.get("amount"), at + "/amount");
					PriceBook.When when = when(ruleNode.get("when"), at + "/when");
					yield (code == null || amount == null) ? null : new PriceBook.Base(code, labels, when, amount);
				}
				case PER_UNIT -> {
					charges++;
					String dimension = dimension(ruleNode.get("dimension"), at + "/dimension",
							EnumSet.of(DimensionSpec.Kind.COUNT, DimensionSpec.Kind.CODES));
					Money rate = positiveAmount(ruleNode.get("rate"), at + "/rate");
					PriceBook.When when = when(ruleNode.get("when"), at + "/when");
					yield (code == null || dimension == null || rate == null) ? null
							: new PriceBook.PerUnit(code, labels, when, dimension, rate);
				}
				case TIERED -> {
					charges++;
					yield tiered(ruleNode, at, code, labels);
				}
				case MINIMUM -> {
					Money amount = positiveAmount(ruleNode.get("amount"), at + "/amount");
					PriceBook.When when = when(ruleNode.get("when"), at + "/when");
					yield (code == null || amount == null) ? null : new PriceBook.Minimum(code, labels, when, amount);
				}
				case SURCHARGE, DISCOUNT -> adjustment(ruleNode, at, type, code, labels);
				case ROUNDING -> {
					roundingRules++;
					yield rounding(ruleNode, at, code, labels);
				}
				case TAX -> {
					PriceBook.Tax tax = tax(ruleNode, at, code, labels);
					if (tax != null) {
						if (inclusiveTax != null && inclusiveTax != tax.inclusive()) {
							problems.add(at + "/inclusive: every tax of a price book must be inclusive, or every "
									+ "tax exclusive");
						}
						inclusiveTax = tax.inclusive();
						if (tax.inclusive() && ++inclusiveTaxes > 1) {
							// OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q3; Plan §3
							// decision D6): how several taxes contained in one price are extracted is not
							// decided, so a price book may contain at most one.
							problems.add(at + "/inclusive: a price book may include at most one tax in its prices");
						}
					}
					yield tax;
				}
			};
			if (rule != null) {
				list.add(rule);
			}
		}
		if (roundingRules != 1) {
			problems.add("/rules: must have exactly one ROUNDING rule, the market's customer-facing rounding");
		}
		if (charges == 0) {
			problems.add("/rules: must have at least one BASE, PER_UNIT or TIERED rule");
		}
		this.ruleCodes = codes;
		return list;
	}

	private PriceBook.@Nullable Tiered tiered(JsonNode node, String at, @Nullable String code,
			Map<String, String> labels) {
		String dimension = dimension(node.get("dimension"), at + "/dimension", EnumSet.of(DimensionSpec.Kind.COUNT));
		PriceBook.TierMode mode = enumValue(node.get("mode"), PriceBook.TierMode.class, at + "/mode");
		PriceBook.When when = when(node.get("when"), at + "/when");
		JsonNode tiersNode = node.get("tiers");
		if (tiersNode == null || !tiersNode.isArray() || tiersNode.isEmpty() || tiersNode.size() > MAX_TIERS) {
			problems.add(at + "/tiers: must list 1 to " + MAX_TIERS + " tiers");
			return null;
		}
		List<PriceBook.Tier> tiers = new ArrayList<>();
		long below = 0;
		boolean ok = true;
		for (int i = 0; i < tiersNode.size(); i++) {
			String tierAt = at + "/tiers/" + i;
			JsonNode tierNode = tiersNode.get(i);
			if (!tierNode.isObject()) {
				problems.add(tierAt + ": must be an object");
				ok = false;
				continue;
			}
			unknownProperties(tierNode, tierAt, Set.of("upTo", "amount"));
			boolean last = i == tiersNode.size() - 1;
			Long upTo = null;
			JsonNode upToNode = tierNode.get("upTo");
			if (last) {
				if (upToNode != null) {
					problems.add(tierAt + "/upTo: the last tier has no upTo, so that every count is covered");
					ok = false;
				}
			}
			else {
				upTo = integer(upToNode);
				if (upTo == null || upTo <= below) {
					problems.add(tierAt + "/upTo: must be a whole number greater than " + below
							+ " (the previous tier's upTo)");
					ok = false;
				}
				else {
					below = upTo;
				}
			}
			Money amount = amount(tierNode.get("amount"), tierAt + "/amount");
			if (amount == null) {
				ok = false;
			}
			else {
				tiers.add(new PriceBook.Tier(upTo, amount));
			}
		}
		if (!ok || code == null || dimension == null || mode == null) {
			return null;
		}
		return new PriceBook.Tiered(code, labels, when, dimension, mode, tiers);
	}

	private PriceBook.@Nullable Adjustment adjustment(JsonNode node, String at, PriceRuleType type,
			@Nullable String code, Map<String, String> labels) {
		PriceBook.When when = when(node.get("when"), at + "/when");
		JsonNode percentNode = node.get("percent");
		JsonNode amountNode = node.get("amount");
		if ((percentNode == null) == (amountNode == null)) {
			problems.add(at + ": a " + type + " has either a percent or an amount");
			return null;
		}
		BigDecimal percent = null;
		Money amount = null;
		if (percentNode != null) {
			percent = percent(percentNode, at + "/percent", false);
			if (percent == null) {
				return null;
			}
		}
		else {
			amount = positiveAmount(amountNode, at + "/amount");
			if (amount == null) {
				return null;
			}
		}
		return (code == null) ? null : new PriceBook.Adjustment(code, type, labels, when, percent, amount);
	}

	private PriceBook.@Nullable Rounding rounding(JsonNode node, String at, @Nullable String code,
			Map<String, String> labels) {
		RoundingMode mode = roundingMode(node.get("mode"), at + "/mode");
		RoundingMode lineMode = roundingMode(node.get("lineMode"), at + "/lineMode");
		JsonNode incrementNode = node.get("increment");
		BigDecimal increment = null;
		if (incrementNode == null || !incrementNode.isString() || !AMOUNT.matcher(incrementNode.stringValue()).matches()
				|| new BigDecimal(incrementNode.stringValue()).signum() <= 0) {
			problems.add(at + "/increment: must be a positive decimal string, for example \"1\" or \"0.05\"");
		}
		else {
			increment = new BigDecimal(incrementNode.stringValue());
			if (currency != null && increment.stripTrailingZeros().scale() > currency.exponent()) {
				problems.add(at + "/increment: " + incrementNode.stringValue() + " is finer than the minor unit of "
						+ currency.code());
				increment = null;
			}
		}
		if (code == null || mode == null || lineMode == null || increment == null) {
			return null;
		}
		return new PriceBook.Rounding(code, labels, increment, mode, lineMode);
	}

	private PriceBook.@Nullable Tax tax(JsonNode node, String at, @Nullable String code, Map<String, String> labels) {
		BigDecimal rate = percent(node.get("rate"), at + "/rate", true);
		JsonNode inclusiveNode = node.get("inclusive");
		if (inclusiveNode == null || !inclusiveNode.isBoolean()) {
			problems.add(at + "/inclusive: must be true (the price includes the tax) or false (the tax is added)");
		}
		RoundingMode mode = roundingMode(node.get("mode"), at + "/mode");
		if (code == null || rate == null || inclusiveNode == null || !inclusiveNode.isBoolean() || mode == null) {
			return null;
		}
		return new PriceBook.Tax(code, labels, rate, inclusiveNode.booleanValue(), mode);
	}

	private PriceBook.When when(@Nullable JsonNode node, String at) {
		if (node == null) {
			return PriceBook.When.ALWAYS;
		}
		if (!node.isObject()) {
			problems.add(at + ": must be an object");
			return PriceBook.When.ALWAYS;
		}
		unknownProperties(node, at, Set.of("variants", "conditions", "dimensions"));
		Set<String> whenVariants = new HashSet<>();
		JsonNode variantsNode = node.get("variants");
		if (variantsNode != null) {
			if (!variantsNode.isArray() || variantsNode.isEmpty()) {
				problems.add(at + "/variants: must list at least one variant");
			}
			else {
				for (int i = 0; i < variantsNode.size(); i++) {
					String code = code(variantsNode.get(i), at + "/variants/" + i);
					if (code != null && !variants.contains(code)) {
						problems.add(at + "/variants/" + i + ": '" + code + "' is not one of the price book's variants");
					}
					else if (code != null) {
						whenVariants.add(code);
					}
				}
			}
		}
		Set<PriceCondition> conditions = conditions(node.get("conditions"), at + "/conditions");
		List<PriceBook.DimensionTest> tests = new ArrayList<>();
		JsonNode testsNode = node.get("dimensions");
		if (testsNode != null) {
			if (!testsNode.isArray() || testsNode.isEmpty()) {
				problems.add(at + "/dimensions: must list at least one dimension test");
			}
			else {
				for (int i = 0; i < testsNode.size(); i++) {
					PriceBook.DimensionTest test = dimensionTest(testsNode.get(i), at + "/dimensions/" + i);
					if (test != null) {
						tests.add(test);
					}
				}
			}
		}
		return new PriceBook.When(whenVariants, conditions, tests);
	}

	private PriceBook.@Nullable DimensionTest dimensionTest(JsonNode node, String at) {
		if (!node.isObject()) {
			problems.add(at + ": must be an object");
			return null;
		}
		unknownProperties(node, at, Set.of("dimension", "equals", "in", "includes", "atLeast", "atMost"));
		String dimension = dimension(node.get("dimension"), at + "/dimension", EnumSet.allOf(DimensionSpec.Kind.class));
		if (dimension == null) {
			return null;
		}
		DimensionSpec.Kind kind = dimensions.get(dimension);
		JsonNode equals = node.get("equals");
		JsonNode in = node.get("in");
		JsonNode includes = node.get("includes");
		JsonNode atLeast = node.get("atLeast");
		JsonNode atMost = node.get("atMost");
		String wrong = at + ": dimension '" + dimension + "' is a " + kind + "; test it with ";
		return switch (kind) {
			case CODE -> {
				if (includes != null || atLeast != null || atMost != null || (equals == null) == (in == null)) {
					problems.add(wrong + "either equals (a code) or in (a list of codes)");
					yield null;
				}
				Set<String> codes = new HashSet<>();
				if (equals != null) {
					String code = dimensionCode(equals, at + "/equals");
					if (code != null) {
						codes.add(code);
					}
				}
				else if (!in.isArray() || in.isEmpty()) {
					problems.add(at + "/in: must list at least one code");
				}
				else {
					for (int i = 0; i < in.size(); i++) {
						String code = dimensionCode(in.get(i), at + "/in/" + i);
						if (code != null) {
							codes.add(code);
						}
					}
				}
				yield codes.isEmpty() ? null : new PriceBook.CodeIn(dimension, codes);
			}
			case FLAG -> {
				if (in != null || includes != null || atLeast != null || atMost != null || equals == null
						|| !equals.isBoolean()) {
					problems.add(wrong + "equals (true or false)");
					yield null;
				}
				yield new PriceBook.FlagIs(dimension, equals.booleanValue());
			}
			case COUNT -> {
				if (in != null || includes != null || (equals != null && (atLeast != null || atMost != null))
						|| (equals == null && atLeast == null && atMost == null)) {
					problems.add(wrong + "equals, or atLeast and/or atMost (whole numbers)");
					yield null;
				}
				Long min = (equals != null) ? integer(equals) : (atLeast != null) ? integer(atLeast) : null;
				Long max = (equals != null) ? min : (atMost != null) ? integer(atMost) : null;
				if ((equals != null && min == null) || (atLeast != null && min == null)
						|| (atMost != null && max == null)) {
					problems.add(at + ": equals, atLeast and atMost must be whole numbers");
					yield null;
				}
				if (min != null && max != null && min > max) {
					problems.add(at + ": atLeast must not be greater than atMost");
					yield null;
				}
				yield new PriceBook.CountBetween(dimension, min, max);
			}
			case CODES -> {
				if (equals != null || in != null || atLeast != null || atMost != null || includes == null) {
					problems.add(wrong + "includes (a code)");
					yield null;
				}
				String code = dimensionCode(includes, at + "/includes");
				yield (code == null) ? null : new PriceBook.CodesInclude(dimension, code);
			}
		};
	}

	// --- Test cases ---

	private List<PriceBook.TestCase> readTestCases(@Nullable JsonNode node) {
		if (node == null || !node.isArray() || node.isEmpty() || node.size() > MAX_TEST_CASES) {
			problems.add("/testCases: must list 1 to " + MAX_TEST_CASES
					+ " price test cases, each a sample input with its expected price");
			return List.of();
		}
		List<PriceBook.TestCase> cases = new ArrayList<>();
		Set<String> names = new HashSet<>();
		for (int i = 0; i < node.size(); i++) {
			String at = "/testCases/" + i;
			JsonNode caseNode = node.get(i);
			if (!caseNode.isObject()) {
				problems.add(at + ": must be an object");
				continue;
			}
			unknownProperties(caseNode, at, Set.of("name", "input", "expected"));
			String name = code(caseNode.get("name"), at + "/name");
			if (name != null && !names.add(name)) {
				problems.add(at + "/name: repeats test case '" + name + "'");
			}
			PriceInput input = input(caseNode.get("input"), at + "/input");
			JsonNode expected = caseNode.get("expected");
			Money total = null;
			List<PriceBook.ExpectedLine> lines = null;
			if (expected == null || !expected.isObject()) {
				problems.add(at + "/expected: must be an object with the expected total");
			}
			else {
				unknownProperties(expected, at + "/expected", Set.of("total", "lines"));
				total = amount(expected.get("total"), at + "/expected/total");
				lines = expectedLines(expected.get("lines"), at + "/expected/lines");
			}
			if (name != null && input != null && total != null) {
				cases.add(new PriceBook.TestCase(name, input, total, lines));
			}
		}
		return cases;
	}

	private @Nullable PriceInput input(@Nullable JsonNode node, String at) {
		if (node == null || !node.isObject()) {
			problems.add(at + ": must be an object with the variant, dimensions and conditions");
			return null;
		}
		unknownProperties(node, at, Set.of("variant", "dimensions", "conditions"));
		String variant = code(node.get("variant"), at + "/variant");
		if (variant != null && !variants.contains(variant)) {
			problems.add(at + "/variant: '" + variant + "' is not one of the price book's variants");
			variant = null;
		}
		Map<String, DimensionValue> values = new TreeMap<>();
		JsonNode dimensionsNode = node.get("dimensions");
		boolean ok = true;
		if (dimensionsNode != null) {
			if (!dimensionsNode.isObject()) {
				problems.add(at + "/dimensions: must be an object of dimension values");
				ok = false;
			}
			else {
				for (String key : dimensionsNode.propertyNames()) {
					DimensionValue value = dimensionValue(dimensionsNode.get(key), at + "/dimensions/" + key, key);
					if (value == null) {
						ok = false;
					}
					else {
						values.put(key, value);
					}
				}
			}
		}
		Set<PriceCondition> conditions = conditions(node.get("conditions"), at + "/conditions");
		if (variant == null || !ok) {
			return null;
		}
		return new PriceInput(variant, new PricingDimensions(values), conditions);
	}

	private @Nullable DimensionValue dimensionValue(JsonNode node, String at, String key) {
		DimensionSpec.Kind kind = dimensions.get(key);
		if (kind == null) {
			problems.add(at + ": '" + key + "' is not one of the price book's dimensions");
			return null;
		}
		DimensionValue value = PriceDimensionsJson.value(node);
		if (value == null || PriceCalculator.kind(value) != kind) {
			problems.add(at + ": must be a " + kind + " value (" + switch (kind) {
				case COUNT -> "a whole number";
				case CODE -> "a code";
				case FLAG -> "true or false";
				case CODES -> "a list of different codes";
			} + ")");
			return null;
		}
		return value;
	}

	private @Nullable List<PriceBook.ExpectedLine> expectedLines(@Nullable JsonNode node, String at) {
		if (node == null) {
			return null;
		}
		if (!node.isArray()) {
			problems.add(at + ": must list the expected lines, each a rule code and an amount");
			return null;
		}
		List<PriceBook.ExpectedLine> lines = new ArrayList<>();
		for (int i = 0; i < node.size(); i++) {
			String lineAt = at + "/" + i;
			JsonNode lineNode = node.get(i);
			if (!lineNode.isObject()) {
				problems.add(lineAt + ": must be an object");
				continue;
			}
			unknownProperties(lineNode, lineAt, Set.of("rule", "amount"));
			String rule = code(lineNode.get("rule"), lineAt + "/rule");
			if (rule != null && !ruleCodes.contains(rule)) {
				// The rules are read before the test cases.
				problems.add(lineAt + "/rule: '" + rule + "' is not a rule of the price book");
				rule = null;
			}
			Money amount = signedAmount(lineNode.get("amount"), lineAt + "/amount");
			if (rule != null && amount != null) {
				lines.add(new PriceBook.ExpectedLine(rule, amount));
			}
		}
		return lines;
	}

	// --- Values ---

	private Set<PriceCondition> conditions(@Nullable JsonNode node, String at) {
		if (node == null) {
			return Set.of();
		}
		if (!node.isArray()) {
			problems.add(at + ": must list conditions, for example [\"PUBLIC_HOLIDAY\"]");
			return Set.of();
		}
		Set<PriceCondition> conditions = EnumSet.noneOf(PriceCondition.class);
		for (int i = 0; i < node.size(); i++) {
			PriceCondition condition = enumValue(node.get(i), PriceCondition.class, at + "/" + i);
			if (condition != null && !conditions.add(condition)) {
				problems.add(at + "/" + i + ": repeats condition " + condition);
			}
		}
		return conditions;
	}

	private @Nullable String dimension(@Nullable JsonNode node, String at, Set<DimensionSpec.Kind> kinds) {
		if (node == null || !node.isString()) {
			problems.add(at + ": must name one of the price book's dimensions");
			return null;
		}
		String key = node.stringValue();
		DimensionSpec.Kind kind = dimensions.get(key);
		if (kind == null) {
			problems.add(at + ": '" + key + "' is not one of the price book's dimensions");
			return null;
		}
		if (!kinds.contains(kind)) {
			problems.add(at + ": dimension '" + key + "' is a " + kind + "; this rule needs a " + kinds);
			return null;
		}
		return key;
	}

	private @Nullable String dimensionCode(JsonNode node, String at) {
		if (!node.isString() || !DIMENSION_ID.matcher(node.stringValue()).matches()) {
			problems.add(at + ": must be a code: lower-case letters, digits and underscores, starting with a letter");
			return null;
		}
		return node.stringValue();
	}

	private @Nullable String code(@Nullable JsonNode node, String at) {
		if (node == null || !node.isString() || node.stringValue().length() > MAX_CODE_LENGTH
				|| !CODE.matcher(node.stringValue()).matches()) {
			problems.add(at + ": must be a code: lower-case letters and digits in words joined by hyphens, at most "
					+ MAX_CODE_LENGTH + " characters");
			return null;
		}
		return node.stringValue();
	}

	private Map<String, String> labels(@Nullable JsonNode node, String at) {
		if (node == null || !node.isObject() || node.isEmpty() || node.size() > MAX_LANGUAGES) {
			problems.add(at + ": must give the line's text in 1 to " + MAX_LANGUAGES
					+ " languages, for example {\"en\": \"...\", \"am\": \"...\"}");
			return Map.of();
		}
		Map<String, String> labels = new LinkedHashMap<>();
		Optional<Set<String>> offered = rules.marketLanguages().get();
		if (!node.has(REQUIRED_LANGUAGE)) {
			problems.add(at + ": must give the text in English (\"" + REQUIRED_LANGUAGE + "\")");
		}
		for (String language : node.propertyNames()) {
			JsonNode text = node.get(language);
			if (!LANGUAGE_CODE.matcher(language).matches()) {
				problems.add(at + "/" + language
						+ ": must be a language code of two or three lower-case letters, without a region, for "
						+ "example \"am\"");
			}
			else if (offered.isPresent() && !offered.get().contains(language)) {
				problems.add(at + "/" + language + ": is not a language of the market");
			}
			else if (!text.isString() || text.stringValue().isBlank()
					|| text.stringValue().codePointCount(0, text.stringValue().length()) > MAX_LABEL_LENGTH
					|| text.stringValue().chars().anyMatch(Character::isISOControl)) {
				problems.add(at + "/" + language + ": must be text of 1 to " + MAX_LABEL_LENGTH
						+ " characters without control characters");
			}
			else {
				labels.put(language, text.stringValue());
			}
		}
		return labels;
	}

	private @Nullable Money positiveAmount(@Nullable JsonNode node, String at) {
		Money amount = amount(node, at);
		if (amount != null && !amount.isPositive()) {
			problems.add(at + ": must be greater than zero");
			return null;
		}
		return amount;
	}

	/** A non-negative amount in the book's currency, at its precision. */
	private @Nullable Money amount(@Nullable JsonNode node, String at) {
		if (node == null || !node.isString() || !AMOUNT.matcher(node.stringValue()).matches()) {
			problems.add(at + ": must be a decimal string, for example \"1250.00\", with at most 15 integer digits");
			return null;
		}
		return aligned(new BigDecimal(node.stringValue()), at);
	}

	private @Nullable Money signedAmount(@Nullable JsonNode node, String at) {
		if (node == null || !node.isString() || !SIGNED_AMOUNT.matcher(node.stringValue()).matches()) {
			problems.add(at + ": must be a decimal string, for example \"-50.00\", with at most 15 integer digits");
			return null;
		}
		return aligned(new BigDecimal(node.stringValue()), at);
	}

	private @Nullable Money aligned(BigDecimal value, String at) {
		if (currency == null) {
			return null;
		}
		Money money = Money.of(value, currency.code());
		if (!money.isAlignedTo(currency)) {
			problems.add(at + ": " + value.toPlainString() + " has more decimal places than " + currency.code()
					+ " allows (" + currency.exponent() + ")");
			return null;
		}
		return money.toCurrencyPrecision(currency);
	}

	private @Nullable BigDecimal percent(@Nullable JsonNode node, String at, boolean zeroAllowed) {
		if (node == null || !node.isString() || !PERCENT.matcher(node.stringValue()).matches()) {
			problems.add(at + ": must be a percentage as a decimal string, for example \"15\" or \"7.5\", with at "
					+ "most 4 decimal places");
			return null;
		}
		BigDecimal value = new BigDecimal(node.stringValue());
		if (value.compareTo(HUNDRED) > 0 || value.signum() < 0 || (!zeroAllowed && value.signum() == 0)) {
			problems.add(at + ": must be " + (zeroAllowed ? "from 0" : "greater than 0") + " up to 100");
			return null;
		}
		return value;
	}

	private @Nullable RoundingMode roundingMode(@Nullable JsonNode node, String at) {
		if (node == null || !node.isString() || !ROUNDING_MODES.contains(node.stringValue())) {
			problems.add(at + ": must be one of " + new TreeSet<>(ROUNDING_MODES));
			return null;
		}
		return RoundingMode.valueOf(node.stringValue());
	}

	private <E extends Enum<E>> @Nullable E enumValue(@Nullable JsonNode node, Class<E> type, String at) {
		if (node != null && node.isString()) {
			for (E value : type.getEnumConstants()) {
				if (value.name().equals(node.stringValue())) {
					return value;
				}
			}
		}
		List<String> names = new ArrayList<>();
		for (E value : type.getEnumConstants()) {
			names.add(value.name());
		}
		problems.add(at + ": must be one of " + names);
		return null;
	}

	private static @Nullable Long integer(@Nullable JsonNode node) {
		if (node == null || !node.isIntegralNumber()) {
			return null;
		}
		try {
			return node.decimalValue().longValueExact();
		}
		catch (ArithmeticException ex) {
			return null;
		}
	}

	private void unknownProperties(JsonNode node, String at, Set<String> allowed) {
		for (String property : node.propertyNames()) {
			if (!allowed.contains(property)) {
				problems.add(at + "/" + property + ": is not a property here");
			}
		}
	}

}

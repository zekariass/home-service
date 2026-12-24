package com.homeservice.api.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * A price book as read from a configuration version's content by {@link PriceBookReader}: the
 * currency, the variants it prices, the dimensions its rules read, its rules in evaluation order
 * and its price test cases. Internal to the pricing module.
 *
 * @param currency the currency of every amount
 * @param variants the variant codes it prices
 * @param dimensions the dimensions its rules and test cases read, with their kinds
 * @param rules the rules, grouped in {@link PriceRuleType} order
 * @param testCases the sample inputs with their expected prices (Design §5.6)
 */
record PriceBook(CurrencyDefinition currency, Set<String> variants, Map<String, DimensionSpec.Kind> dimensions,
		List<Rule> rules, List<TestCase> testCases) {

	PriceBook {
		Objects.requireNonNull(currency, "currency");
		variants = Set.copyOf(variants);
		dimensions = Map.copyOf(dimensions);
		rules = List.copyOf(rules);
		testCases = List.copyOf(testCases);
	}

	/** The one rounding rule every price book has. */
	Rounding rounding() {
		return rules.stream()
			.filter(Rounding.class::isInstance)
			.map(Rounding.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("A price book has a rounding rule"));
	}

	/** A rule of a price book. */
	sealed interface Rule {

		String code();

		PriceRuleType type();

		Map<String, String> labels();

	}

	/** A rule that applies only when its condition holds. */
	sealed interface ConditionalRule extends Rule {

		When when();

	}

	/** {@link PriceRuleType#BASE}: a fixed amount. */
	record Base(String code, Map<String, String> labels, When when, Money amount) implements ConditionalRule {

		@Override
		public PriceRuleType type() {
			return PriceRuleType.BASE;
		}

	}

	/** {@link PriceRuleType#PER_UNIT}: a rate per unit of a count, or per code of a code list. */
	record PerUnit(String code, Map<String, String> labels, When when, String dimension, Money rate)
			implements ConditionalRule {

		@Override
		public PriceRuleType type() {
			return PriceRuleType.PER_UNIT;
		}

	}

	/** {@link PriceRuleType#TIERED}: an amount by the tier a count falls in. */
	record Tiered(String code, Map<String, String> labels, When when, String dimension, TierMode mode,
			List<Tier> tiers) implements ConditionalRule {

		Tiered {
			tiers = List.copyOf(tiers);
		}

		@Override
		public PriceRuleType type() {
			return PriceRuleType.TIERED;
		}

	}

	/** How a tiered rule turns a count into an amount. */
	enum TierMode {

		/** The amount of the tier the count falls in, whatever the count within it. */
		FLAT,

		/** The count times the per-unit amount of the tier the count falls in. */
		VOLUME,

		/** Each unit at the per-unit amount of the tier that unit falls in. */
		GRADUATED

	}

	/**
	 * One tier: counts up to and including {@code upTo} (above the previous tier's), or every
	 * higher count for the last tier.
	 */
	record Tier(@Nullable Long upTo, Money amount) {

	}

	/** {@link PriceRuleType#MINIMUM}: the least the charges may come to. */
	record Minimum(String code, Map<String, String> labels, When when, Money amount) implements ConditionalRule {

		@Override
		public PriceRuleType type() {
			return PriceRuleType.MINIMUM;
		}

	}

	/**
	 * {@link PriceRuleType#SURCHARGE} or {@link PriceRuleType#DISCOUNT}: a fixed amount or a
	 * percentage; exactly one of the two is set.
	 */
	record Adjustment(String code, PriceRuleType type, Map<String, String> labels, When when,
			@Nullable BigDecimal percent, @Nullable Money amount) implements ConditionalRule {

		Adjustment {
			if (type != PriceRuleType.SURCHARGE && type != PriceRuleType.DISCOUNT) {
				throw new IllegalArgumentException("An adjustment is a surcharge or a discount: " + type);
			}
			if ((percent == null) == (amount == null)) {
				throw new IllegalArgumentException("An adjustment has a percentage or an amount");
			}
		}

	}

	/** {@link PriceRuleType#ROUNDING}: the customer-facing rounding and the line rounding mode. */
	record Rounding(String code, Map<String, String> labels, BigDecimal increment, RoundingMode mode,
			RoundingMode lineMode) implements Rule {

		@Override
		public PriceRuleType type() {
			return PriceRuleType.ROUNDING;
		}

		MoneyRounding customerFacing(CurrencyDefinition currency) {
			return MoneyRounding.toIncrement(currency, increment, mode);
		}

		MoneyRounding lines(CurrencyDefinition currency) {
			return MoneyRounding.toMinorUnit(currency, lineMode);
		}

		PriceRounding view() {
			return new PriceRounding(increment, mode, lineMode);
		}

	}

	/** {@link PriceRuleType#TAX}: a rate, added or already included, rounded with its own mode. */
	record Tax(String code, Map<String, String> labels, BigDecimal rate, boolean inclusive, RoundingMode mode)
			implements Rule {

		@Override
		public PriceRuleType type() {
			return PriceRuleType.TAX;
		}

	}

	/**
	 * When a rule applies: all of its parts must hold. An empty part always holds.
	 *
	 * @param variants the variants it applies to, or empty for all
	 * @param conditions the conditions that must all hold
	 * @param dimensions the tests on dimensions that must all pass
	 */
	record When(Set<String> variants, Set<PriceCondition> conditions, List<DimensionTest> dimensions) {

		static final When ALWAYS = new When(Set.of(), Set.of(), List.of());

		When {
			variants = Set.copyOf(variants);
			conditions = Set.copyOf(conditions);
			dimensions = List.copyOf(dimensions);
		}

		boolean holds(PriceInput input) {
			if (!variants.isEmpty() && !variants.contains(input.variantCode())) {
				return false;
			}
			if (!input.conditions().containsAll(conditions)) {
				return false;
			}
			return dimensions.stream().allMatch(test -> test.passes(input));
		}

	}

	/** A test on one dimension. An absent dimension fails every test. */
	sealed interface DimensionTest {

		String dimension();

		boolean passes(DimensionValue value);

		default boolean passes(PriceInput input) {
			Optional<DimensionValue> value = input.dimensions().get(dimension());
			return value.isPresent() && passes(value.get());
		}

	}

	/** A code dimension is one of these codes. */
	record CodeIn(String dimension, Set<String> codes) implements DimensionTest {

		CodeIn {
			codes = Set.copyOf(codes);
		}

		@Override
		public boolean passes(DimensionValue value) {
			return value instanceof DimensionValue.Code code && codes.contains(code.value());
		}

	}

	/** A flag dimension has this value. */
	record FlagIs(String dimension, boolean expected) implements DimensionTest {

		@Override
		public boolean passes(DimensionValue value) {
			return value instanceof DimensionValue.Flag flag && flag.value() == expected;
		}

	}

	/** A count dimension is within these bounds, each inclusive and optional. */
	record CountBetween(String dimension, @Nullable Long atLeast, @Nullable Long atMost) implements DimensionTest {

		@Override
		public boolean passes(DimensionValue value) {
			return value instanceof DimensionValue.Count count && (atLeast == null || count.value() >= atLeast)
					&& (atMost == null || count.value() <= atMost);
		}

	}

	/** A code-list dimension includes this code. */
	record CodesInclude(String dimension, String code) implements DimensionTest {

		@Override
		public boolean passes(DimensionValue value) {
			return value instanceof DimensionValue.Codes codes && codes.values().contains(code);
		}

	}

	/**
	 * A price test case (Design §5.6): a sample input and the price it must give.
	 *
	 * @param name unique in its price book
	 * @param input the sample input
	 * @param expectedTotal the total it must give
	 * @param expectedLines the lines it must give (rule code and amount, in order), or
	 * {@code null} to check the total only
	 */
	record TestCase(String name, PriceInput input, Money expectedTotal, @Nullable List<ExpectedLine> expectedLines) {

		TestCase {
			expectedLines = (expectedLines == null) ? null : List.copyOf(expectedLines);
		}

		/** Whether a quote matches what this case expects. */
		boolean matches(PriceQuote quote) {
			if (!quote.total().equals(expectedTotal)) {
				return false;
			}
			if (expectedLines == null) {
				return true;
			}
			List<ExpectedLine> actual = quote.lines()
				.stream()
				.map(line -> new ExpectedLine(line.rule(), line.amount()))
				.toList();
			return actual.equals(expectedLines);
		}

	}

	/** An expected line of a test case. */
	record ExpectedLine(String rule, Money amount) {

	}

}

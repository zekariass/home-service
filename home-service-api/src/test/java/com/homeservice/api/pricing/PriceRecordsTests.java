package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PriceBookJson.UNSAVED;
import static com.homeservice.api.pricing.PriceBookJson.count;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.shared.money.Money;

/**
 * The published price records: a total is always the sum of its lines, and amounts and dimension
 * values stay out of {@code toString} (they describe a customer's order and home, and end up in
 * logs). Amounts are illustrative.
 */
class PriceRecordsTests {

	static final PriceRounding ROUNDING = new PriceRounding(BigDecimal.ONE, RoundingMode.HALF_UP, RoundingMode.HALF_UP);

	static PriceLine line(String rule, String amount, boolean informational) {
		return new PriceLine(rule, informational ? PriceRuleType.TAX : PriceRuleType.BASE, Map.of("en", "Illustrative"),
				null, null, null, Money.of(amount, "ETB"), informational);
	}

	@Test
	void theTotalMustBeTheSumOfTheLinesThatCount() {
		List<PriceLine> lines = List.of(line("visit", "1150.00", false), line("vat", "150.00", true));

		assertThat(new PriceQuote(UNSAVED, "test-service", "regular", lines, Money.of("1150.00", "ETB"), ROUNDING)
			.total()).isEqualTo(Money.of("1150", "ETB"));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PriceQuote(UNSAVED, "test-service", "regular", lines, Money.of("1300.00", "ETB"),
					ROUNDING))
			.withMessage("A price's total must be the sum of its lines");
	}

	@Test
	void aPriceCannotBeNegative() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PriceQuote(UNSAVED, "test-service", "regular", List.of(line("credit", "-5.00", false)),
					Money.of("-5.00", "ETB"), ROUNDING))
			.withMessage("A price cannot be negative");
	}

	@Test
	void onlyATaxLineCanBeInformational() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PriceLine("visit", PriceRuleType.BASE, Map.of(), null, null, null,
					Money.of("1.00", "ETB"), true));
	}

	@Test
	void amountsAndDimensionValuesStayOutOfToString() {
		PriceQuote quote = new PriceQuote(UNSAVED, "test-service", "regular", List.of(line("visit", "4321.00", false)),
				Money.of("4321.00", "ETB"), ROUNDING);
		PriceInput input = new PriceInput("regular", new PricingDimensions(Map.of("bedrooms", count(7))),
				Set.of(PriceCondition.SAME_DAY));

		assertThat(quote.toString()).doesNotContain("4321").contains("lines=1");
		assertThat(quote.lines().get(0).toString()).doesNotContain("4321").contains("visit");
		assertThat(input.toString()).doesNotContain("7").contains("bedrooms", "SAME_DAY");
	}

	static PriceQuote quote(String total, PriceLine... lines) {
		return new PriceQuote(UNSAVED, "test-service", "regular", List.of(lines), Money.of(total, "ETB"), ROUNDING);
	}

	static final ConfigVersionRef SUPERSEDED = new ConfigVersionRef("pricing.price-book", "test-service", 1);

	static final PriceBookVersion TESTED = new PriceBookVersion(
			new ConfigVersionRef("pricing.price-book", "test-service", 2), "1".repeat(64));

	static PriceTestRun run(PriceTestCaseResult... results) {
		return new PriceTestRun(TESTED, SUPERSEDED, List.of(results));
	}

	static PriceTestCaseResult passed(String name, String total) {
		return new PriceTestCaseResult(TESTED.ref(), name, PriceTestCaseResult.Outcome.PASSED, Money.of(total, "ETB"),
				quote(total, line("visit", total, false)), null);
	}

	static PriceTestCaseResult removed(String name, String total) {
		return new PriceTestCaseResult(SUPERSEDED, name, PriceTestCaseResult.Outcome.REMOVED, Money.of(total, "ETB"),
				null, "gone");
	}

	@Test
	void aTestRunsFingerprintChangesWithAnyOutcomeOrPrice() {
		PriceTestRun run = run(passed("one", "8765.00"));

		assertThat(run.fingerprint()).isEqualTo(run(passed("one", "8765.00")).fingerprint()).hasSize(64);
		assertThat(run.fingerprint()).isNotEqualTo(run(passed("one", "8766.00")).fingerprint())
			.isNotEqualTo(run(passed("one", "8765.00"), removed("two", "1.00")).fingerprint())
			.isNotEqualTo(new PriceTestRun(TESTED, null, List.of(passed("one", "8765.00"))).fingerprint());
	}

	@Test
	void aTestRunsSummaryNamesTheFailuresWithoutPrices() {
		PriceTestRun run = run(passed("one", "8765.00"), removed("two", "4321.00"));

		assertThat(run.passed()).isFalse();
		assertThat(run.ownTestCasesPassed()).isTrue();
		assertThat(run.summary()).contains(run.fingerprint(), "1 of 2 passed",
				"pricing.price-book/test-service/1#two REMOVED").doesNotContain("8765", "4321");
		assertThat(run.toString()).doesNotContain("8765", "4321");
	}

	@Test
	void aTestCaseThatWasNotPricedHasNoPriceAndSaysWhy() {
		assertThatIllegalArgumentException().isThrownBy(() -> new PriceTestCaseResult(SUPERSEDED, "two",
				PriceTestCaseResult.Outcome.REMOVED, Money.of("1.00", "ETB"), quote("1.00", line("visit", "1.00", false)),
				null));
		assertThatIllegalArgumentException().isThrownBy(() -> new PriceTestCaseResult(SUPERSEDED, "two",
				PriceTestCaseResult.Outcome.INPUT_CHANGED, Money.of("1.00", "ETB"), null, null));
	}

	@Test
	void reproducingComparesEveryLineAndTheTotal() {
		PriceQuote stored = quote("1150.00", line("visit", "1000.00", false), line("vat", "150.00", false));

		assertThat(PricingService.differences(stored, quote("1150.00", line("visit", "1000.00", false),
				line("vat", "150.00", false)))).isEmpty();
		assertThat(PricingService.differences(stored, quote("1151.00", line("visit", "1000.00", false),
				line("vat", "151.00", false)))).containsExactly("line 1 (vat)", "total");
		assertThat(PricingService.differences(stored, quote("1000.00", line("visit", "1000.00", false))))
			.containsExactly("line 1 (vat)", "total");
		assertThat(PricingService.differences(stored, quote("1150.00", line("visit", "1000.00", false),
				line("vat", "150.00", false), line("extra", "0.00", false)))).containsExactly("line 2 (extra)");
	}

	@Test
	void percentagesAndIncrementsAreComparedByValue() {
		assertThat(new PriceRounding(new BigDecimal("1.00"), RoundingMode.HALF_UP, RoundingMode.DOWN))
			.isEqualTo(new PriceRounding(new BigDecimal("1"), RoundingMode.HALF_UP, RoundingMode.DOWN));
		assertThat(new PriceRounding(new BigDecimal("1E+2"), RoundingMode.HALF_UP, RoundingMode.DOWN).increment())
			.isEqualTo(new BigDecimal("100"));
	}

}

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

	@Test
	void percentagesAndIncrementsAreComparedByValue() {
		assertThat(new PriceRounding(new BigDecimal("1.00"), RoundingMode.HALF_UP, RoundingMode.DOWN))
			.isEqualTo(new PriceRounding(new BigDecimal("1"), RoundingMode.HALF_UP, RoundingMode.DOWN));
		assertThat(new PriceRounding(new BigDecimal("1E+2"), RoundingMode.HALF_UP, RoundingMode.DOWN).increment())
			.isEqualTo(new BigDecimal("100"));
	}

}

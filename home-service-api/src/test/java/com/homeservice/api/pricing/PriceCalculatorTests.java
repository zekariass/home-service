package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PriceBookJson.UGX;
import static com.homeservice.api.pricing.PriceBookJson.base;
import static com.homeservice.api.pricing.PriceBookJson.book;
import static com.homeservice.api.pricing.PriceBookJson.code;
import static com.homeservice.api.pricing.PriceBookJson.codes;
import static com.homeservice.api.pricing.PriceBookJson.count;
import static com.homeservice.api.pricing.PriceBookJson.flag;
import static com.homeservice.api.pricing.PriceBookJson.input;
import static com.homeservice.api.pricing.PriceBookJson.price;
import static com.homeservice.api.pricing.PriceBookJson.regular;
import static com.homeservice.api.pricing.PriceBookJson.rounding;
import static com.homeservice.api.pricing.PriceBookJson.rule;
import static com.homeservice.api.pricing.PriceBookJson.tax;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.homeservice.api.shared.money.Money;

/**
 * Every rule type of {@link PriceCalculator}, in ETB (2 decimals) and UGX (0 decimals), and the
 * evaluation order (Plan P0.23: "every rule type has tests, including 0-decimal UGX"). All
 * amounts and percentages are illustrative (Design §5.2).
 */
class PriceCalculatorTests {

	static final String HALF_UP = "HALF_UP";

	/** Rounding to the minor unit, so a test sees exactly what its rules produced. */
	static final String TO_CENTS = rounding("0.01", HALF_UP, HALF_UP);

	static final String TO_SHILLINGS = rounding("1", HALF_UP, HALF_UP);

	static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

	static Money ugx(String amount) {
		return Money.of(amount, "UGX");
	}

	@Nested
	class Base {

		@Test
		void aBaseRateIsOneLineAndTheTotal() {
			PriceQuote quote = price(book("ETB", Map.of(), List.of(base("visit", "500.00"), TO_CENTS)), regular(Map.of()));

			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::type, PriceLine::amount)
				.containsExactly(tuple("visit", PriceRuleType.BASE, etb("500.00")));
			assertThat(quote.total()).isEqualTo(etb("500.00"));
			assertThat(quote.total().amount().scale()).isEqualTo(2);
			assertThat(quote.lines().get(0).labels()).containsEntry("en", "Illustrative visit");
		}

		@Test
		void aBaseRateCanApplyToOneVariantOnly() {
			String json = book("ETB", Map.of(), List.of(base("visit", "500.00"),
					rule("BASE", "deep-clean", "\"amount\": \"300.00\", \"when\": {\"variants\": [\"deep\"]}"),
					TO_CENTS));

			assertThat(price(json, regular(Map.of())).total()).isEqualTo(etb("500.00"));
			assertThat(price(json, input("deep", Map.of())).total()).isEqualTo(etb("800.00"));
		}

		@Test
		void anAddOnChargeAppliesWhenItsCodeIsSelected() {
			String json = book("ETB", Map.of("extras", "CODES"), List.of(base("visit", "500.00"),
					rule("BASE", "laundry", "\"amount\": \"120.00\", \"when\": {\"dimensions\": "
							+ "[{\"dimension\": \"extras\", \"includes\": \"laundry\"}]}"),
					TO_CENTS));

			assertThat(price(json, regular(Map.of("extras", codes("laundry", "windows")))).total())
				.isEqualTo(etb("620.00"));
			assertThat(price(json, regular(Map.of("extras", codes("windows")))).total()).isEqualTo(etb("500.00"));
			assertThat(price(json, regular(Map.of())).total()).isEqualTo(etb("500.00"));
		}

	}

	@Nested
	class PerUnit {

		@Test
		void aRatePerUnitOfACount() {
			String json = book("ETB", Map.of("bedrooms", "COUNT"), List.of(
					rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"150.00\""), TO_CENTS));

			PriceQuote quote = price(json, regular(Map.of("bedrooms", count(3))));

			assertThat(quote.lines()).extracting(PriceLine::quantity, PriceLine::unitAmount, PriceLine::amount)
				.containsExactly(tuple(3L, etb("150.00"), etb("450.00")));
			assertThat(quote.total()).isEqualTo(etb("450.00"));
		}

		@Test
		void aRatePerSelectedCode() {
			String json = book("ETB", Map.of("extras", "CODES"), List.of(base("visit", "500.00"),
					rule("PER_UNIT", "extras", "\"dimension\": \"extras\", \"rate\": \"100.00\""), TO_CENTS));

			assertThat(price(json, regular(Map.of("extras", codes("laundry", "ironing")))).total())
				.isEqualTo(etb("700.00"));
		}

		@Test
		void anAbsentOrZeroCountAddsNoLine() {
			String json = book("ETB", Map.of("hours", "COUNT"), List.of(base("visit", "500.00"),
					rule("PER_UNIT", "hours", "\"dimension\": \"hours\", \"rate\": \"90.00\""), TO_CENTS));

			assertThat(price(json, regular(Map.of())).lines()).extracting(PriceLine::rule).containsExactly("visit");
			assertThat(price(json, regular(Map.of("hours", count(0)))).lines()).extracting(PriceLine::rule)
				.containsExactly("visit");
		}

	}

	@Nested
	class Tiered {

		static final String TIERS = "\"tiers\": [{\"upTo\": 2, \"amount\": \"200.00\"}, {\"upTo\": 4, \"amount\": "
				+ "\"180.00\"}, {\"amount\": \"150.00\"}]";

		static String tiered(String mode) {
			return book("ETB", Map.of("hours", "COUNT"),
					List.of(rule("TIERED", "hours", "\"dimension\": \"hours\", \"mode\": \"" + mode + "\", " + TIERS),
							TO_CENTS));
		}

		@ParameterizedTest(name = "{0} hours, FLAT: {1}")
		@CsvSource({ "1, 200.00", "2, 200.00", "3, 180.00", "4, 180.00", "5, 150.00", "10, 150.00" })
		void flatTakesTheAmountOfTheTierTheCountFallsIn(long hours, String total) {
			assertThat(price(tiered("FLAT"), regular(Map.of("hours", count(hours)))).total()).isEqualTo(etb(total));
		}

		@ParameterizedTest(name = "{0} hours, VOLUME: {1}")
		@CsvSource({ "2, 400.00", "3, 540.00", "5, 750.00" })
		void volumeChargesEveryUnitAtTheTierRate(long hours, String total) {
			PriceQuote quote = price(tiered("VOLUME"), regular(Map.of("hours", count(hours))));

			assertThat(quote.total()).isEqualTo(etb(total));
			assertThat(quote.lines().get(0).quantity()).isEqualTo(hours);
		}

		@ParameterizedTest(name = "{0} hours, GRADUATED: {1}")
		@CsvSource({ "1, 200.00", "2, 400.00", "3, 580.00", "4, 760.00", "6, 1060.00" })
		void graduatedChargesEachUnitAtItsOwnTier(long hours, String total) {
			// 6 hours: 2 x 200 + 2 x 180 + 2 x 150 = 1060.
			assertThat(price(tiered("GRADUATED"), regular(Map.of("hours", count(hours)))).total())
				.isEqualTo(etb(total));
		}

	}

	@Nested
	class Minimum {

		static final String BOOK = book("ETB", Map.of("bedrooms", "COUNT"), List.of(
				rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"150.00\""),
				rule("MINIMUM", "minimum", "\"amount\": \"600.00\""), TO_CENTS));

		@Test
		void chargesBelowTheMinimumAreToppedUp() {
			PriceQuote quote = price(BOOK, regular(Map.of("bedrooms", count(2))));

			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("bedrooms", etb("300.00")), tuple("minimum", etb("300.00")));
			assertThat(quote.total()).isEqualTo(etb("600.00"));
		}

		@Test
		void chargesAtOrAboveTheMinimumAreNotChanged() {
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(4)))).lines()).extracting(PriceLine::rule)
				.containsExactly("bedrooms");
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(5)))).total()).isEqualTo(etb("750.00"));
		}

	}

	@Nested
	class Surcharge {

		static final String BOOK = book("ETB", Map.of(), List.of(base("visit", "1000.00"),
				rule("SURCHARGE", "holiday", "\"percent\": \"25\", \"when\": {\"conditions\": [\"PUBLIC_HOLIDAY\"]}"),
				rule("SURCHARGE", "same-day", "\"percent\": \"10\", \"when\": {\"conditions\": [\"SAME_DAY\"]}"),
				rule("SURCHARGE", "out-of-hours", "\"amount\": \"75.50\", \"when\": {\"conditions\": [\"OUT_OF_HOURS\"]}"),
				TO_CENTS));

		@Test
		void aSurchargeAppliesOnlyWhenItsConditionHolds() {
			assertThat(price(BOOK, regular(Map.of())).total()).isEqualTo(etb("1000.00"));
			assertThat(price(BOOK, regular(Map.of(), PriceCondition.PUBLIC_HOLIDAY)).lines())
				.extracting(PriceLine::rule, PriceLine::percent, PriceLine::amount)
				.containsExactly(tuple("visit", null, etb("1000.00")),
						tuple("holiday", new BigDecimal("25"), etb("250.00")));
		}

		@Test
		void surchargesDoNotCompound() {
			// 25% and 10% of 1000, not 10% of 1250.
			assertThat(price(BOOK, regular(Map.of(), PriceCondition.PUBLIC_HOLIDAY, PriceCondition.SAME_DAY)).total())
				.isEqualTo(etb("1350.00"));
		}

		@Test
		void aFixedSurchargeAddsItsAmount() {
			assertThat(price(BOOK, regular(Map.of(), PriceCondition.OUT_OF_HOURS)).total()).isEqualTo(etb("1075.50"));
		}

		@Test
		void aPercentageIsTakenOfThePriceAfterTheMinimum() {
			String json = book("ETB", Map.of(), List.of(base("visit", "400.00"),
					rule("MINIMUM", "minimum", "\"amount\": \"600.00\""),
					rule("SURCHARGE", "holiday", "\"percent\": \"25\""), TO_CENTS));

			assertThat(price(json, regular(Map.of())).total()).isEqualTo(etb("750.00"));
		}

	}

	@Nested
	class Discount {

		@Test
		void aPercentageIsTakenOfThePriceAfterSurcharges() {
			String json = book("ETB", Map.of(), List.of(base("visit", "1000.00"),
					rule("SURCHARGE", "holiday", "\"percent\": \"25\""),
					rule("DISCOUNT", "weekly", "\"percent\": \"10\""), TO_CENTS));

			PriceQuote quote = price(json, regular(Map.of()));

			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("visit", etb("1000.00")), tuple("holiday", etb("250.00")),
						tuple("weekly", etb("-125.00")));
			assertThat(quote.total()).isEqualTo(etb("1125.00"));
		}

		@Test
		void discountsDoNotCompound() {
			String json = book("ETB", Map.of(), List.of(base("visit", "1000.00"),
					rule("DISCOUNT", "weekly", "\"percent\": \"10\""), rule("DISCOUNT", "loyal", "\"percent\": \"5\""),
					TO_CENTS));

			assertThat(price(json, regular(Map.of())).total()).isEqualTo(etb("850.00"));
		}

		@Test
		void discountsNeverTakeThePriceBelowZero() {
			String json = book("ETB", Map.of(), List.of(base("visit", "500.00"),
					rule("DISCOUNT", "voucher", "\"amount\": \"400.00\""),
					rule("DISCOUNT", "other", "\"percent\": \"50\""), TO_CENTS));

			PriceQuote quote = price(json, regular(Map.of()));

			// 50% of 500 is 250, but only 100 is left after the first discount.
			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("visit", etb("500.00")), tuple("voucher", etb("-400.00")),
						tuple("other", etb("-100.00")));
			assertThat(quote.total()).isEqualTo(etb("0.00"));
		}

		@Test
		void aDiscountCanTakeThePriceBelowTheMinimumInThePlaceholderOrder() {
			// OPEN-QUESTION Q1: the minimum applies before discounts.
			String json = book("ETB", Map.of(), List.of(base("visit", "300.00"),
					rule("MINIMUM", "minimum", "\"amount\": \"600.00\""),
					rule("DISCOUNT", "weekly", "\"percent\": \"10\""), TO_CENTS));

			assertThat(price(json, regular(Map.of())).total()).isEqualTo(etb("540.00"));
		}

	}

	@Nested
	class Rounding {

		static String book(String rounding) {
			return PriceBookJson.book("ETB", Map.of(), List.of(base("visit", "1233.40"), rounding));
		}

		@ParameterizedTest(name = "to {0} {1}: {2}, rounding line {3}")
		@CsvSource({ "1, HALF_UP, 1233.00, -0.40", "1, CEILING, 1234.00, 0.60", "5, HALF_UP, 1235.00, 1.60",
				"0.05, FLOOR, 1233.40, ''" })
		void thePriceBeforeTaxIsRoundedToTheIncrement(String increment, String mode, String total,
				String roundingLine) {
			PriceQuote quote = price(book(rounding(increment, mode, HALF_UP)), regular(Map.of()));

			assertThat(quote.total()).isEqualTo(etb(total));
			if (roundingLine.isEmpty()) {
				assertThat(quote.lines()).extracting(PriceLine::type).doesNotContain(PriceRuleType.ROUNDING);
			}
			else {
				assertThat(quote.lines()).filteredOn(line -> line.type() == PriceRuleType.ROUNDING)
					.extracting(PriceLine::amount)
					.containsExactly(etb(roundingLine));
			}
			assertThat(quote.rounding()).isEqualTo(new PriceRounding(new BigDecimal(increment), RoundingMode.valueOf(mode),
					RoundingMode.HALF_UP));
		}

		@ParameterizedTest(name = "line mode {0}: {1}")
		@CsvSource({ "HALF_UP, 15.00", "DOWN, 14.99", "HALF_EVEN, 15.00" })
		void aPercentageLineIsRoundedToTheMinorUnitWithTheLineMode(String lineMode, String surcharge) {
			// 15% of ETB 99.99 is 14.9985.
			String json = PriceBookJson.book("ETB", Map.of(), List.of(base("visit", "99.99"),
					rule("SURCHARGE", "holiday", "\"percent\": \"15\""), rounding("0.01", HALF_UP, lineMode)));

			assertThat(price(json, regular(Map.of())).lines()).filteredOn(line -> line.rule().equals("holiday"))
				.extracting(PriceLine::amount)
				.containsExactly(etb(surcharge));
		}

	}

	@Nested
	class Tax {

		@Test
		void anExclusiveTaxIsAddedOnTheRoundedPrice() {
			String json = book("ETB", Map.of(), List.of(base("visit", "999.60"), rounding("1", HALF_UP, HALF_UP),
					tax("vat", "15", false, HALF_UP)));

			PriceQuote quote = price(json, regular(Map.of()));

			// 999.60 rounds to 1000; 15% of 1000 is 150.
			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount, PriceLine::informational)
				.containsExactly(tuple("visit", etb("999.60"), false), tuple("rounding", etb("0.40"), false),
						tuple("vat", etb("150.00"), false));
			assertThat(quote.total()).isEqualTo(etb("1150.00"));
		}

		@Test
		void anInclusiveTaxIsShownButNotAdded() {
			String json = book("ETB", Map.of(), List.of(base("visit", "1150.00"), TO_CENTS,
					tax("vat", "15", true, HALF_UP)));

			PriceQuote quote = price(json, regular(Map.of()));

			// 1150 x 15 / 115 = 150.
			assertThat(quote.lines()).filteredOn(PriceLine::informational)
				.extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("vat", etb("150.00")));
			assertThat(quote.total()).isEqualTo(etb("1150.00"));
		}

		@ParameterizedTest(name = "tax mode {0}: {1}")
		@CsvSource({ "HALF_UP, 15.00", "DOWN, 14.99", "CEILING, 15.00" })
		void aTaxIsRoundedWithItsOwnMode(String mode, String vat) {
			// 15% of 99.99 is 14.9985.
			String json = book("ETB", Map.of(), List.of(base("visit", "99.99"), TO_CENTS, tax("vat", "15", false, mode)));

			assertThat(price(json, regular(Map.of())).lines()).filteredOn(line -> line.rule().equals("vat"))
				.extracting(PriceLine::amount)
				.containsExactly(etb(vat));
		}

		@Test
		void aZeroRatedTaxShowsALineOfZero() {
			String json = book("ETB", Map.of(), List.of(base("visit", "500.00"), TO_CENTS, tax("vat", "0", false, HALF_UP)));

			assertThat(price(json, regular(Map.of())).lines()).extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("visit", etb("500.00")), tuple("vat", etb("0.00")));
		}

	}

	@Nested
	class Ugx {

		/** Every rule type in UGX, which has no minor units. */
		static final String BOOK = book("UGX", Map.of("rooms", "COUNT", "hours", "COUNT"), List.of(
				base("visit", "85000"),
				rule("PER_UNIT", "rooms", "\"dimension\": \"rooms\", \"rate\": \"12500\""),
				rule("TIERED", "hours", "\"dimension\": \"hours\", \"mode\": \"GRADUATED\", \"tiers\": "
						+ "[{\"upTo\": 2, \"amount\": \"0\"}, {\"amount\": \"7000\"}]"),
				rule("MINIMUM", "minimum", "\"amount\": \"100000\""),
				rule("SURCHARGE", "holiday", "\"percent\": \"7.5\", \"when\": {\"conditions\": [\"PUBLIC_HOLIDAY\"]}"),
				rule("DISCOUNT", "weekly", "\"percent\": \"3.3333\""),
				rounding("100", HALF_UP, HALF_UP),
				tax("vat", "18", false, HALF_UP)));

		@Test
		void everyRuleTypeInAZeroDecimalCurrency() {
			PriceQuote quote = price(BOOK, regular(Map.of("rooms", count(3), "hours", count(3)),
					PriceCondition.PUBLIC_HOLIDAY));

			// visit 85000 + rooms 37500 + hours (2 free, 1 x 7000) = 129500, above the minimum;
			// holiday 7.5% = 9712.5 -> 9713; 139213; weekly 3.3333% of 139213 = 4640.37... -> 4640;
			// 134573 rounds to 134600 (+27); VAT 18% of 134600 = 24228; total 158828.
			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount)
				.containsExactly(tuple("visit", ugx("85000")), tuple("rooms", ugx("37500")), tuple("hours", ugx("7000")),
						tuple("holiday", ugx("9713")), tuple("weekly", ugx("-4640")), tuple("rounding", ugx("27")),
						tuple("vat", ugx("24228")));
			assertThat(quote.total()).isEqualTo(ugx("158828"));
			assertThat(quote.lines()).allSatisfy(line -> {
				assertThat(line.amount().isAlignedTo(UGX)).isTrue();
				assertThat(line.amount().amount().scale()).isZero();
			});
			assertThat(quote.total().amount().scale()).isZero();
		}

		@Test
		void theMinimumAndAnIncludedTaxInUgx() {
			String json = book("UGX", Map.of(), List.of(base("visit", "60000"),
					rule("MINIMUM", "minimum", "\"amount\": \"75000\""), rounding("500", "CEILING", HALF_UP),
					tax("vat", "18", true, HALF_UP)));

			PriceQuote quote = price(json, regular(Map.of()));

			// 75000 x 18 / 118 = 11440.67... -> 11441, included.
			assertThat(quote.lines()).extracting(PriceLine::rule, PriceLine::amount, PriceLine::informational)
				.containsExactly(tuple("visit", ugx("60000"), false), tuple("minimum", ugx("15000"), false),
						tuple("vat", ugx("11441"), true));
			assertThat(quote.total()).isEqualTo(ugx("75000"));
		}

		@Test
		void aPercentageInUgxIsRoundedToWholeShillings() {
			String json = book("UGX", Map.of(), List.of(base("visit", "999"),
					rule("SURCHARGE", "holiday", "\"percent\": \"15\""), TO_SHILLINGS));

			// 15% of 999 is 149.85 -> 150.
			assertThat(price(json, regular(Map.of())).total()).isEqualTo(ugx("1149"));
		}

	}

	@Nested
	class Conditions {

		static final String BOOK = book("ETB",
				Map.of("has_pets", "FLAG", "property_type", "CODE", "bedrooms", "COUNT", "extras", "CODES"),
				List.of(base("visit", "500.00"),
						rule("BASE", "pets", "\"amount\": \"50.00\", \"when\": {\"dimensions\": "
								+ "[{\"dimension\": \"has_pets\", \"equals\": true}]}"),
						rule("BASE", "villa", "\"amount\": \"200.00\", \"when\": {\"dimensions\": "
								+ "[{\"dimension\": \"property_type\", \"in\": [\"villa\", \"g_plus_1\"]}]}"),
						rule("BASE", "large", "\"amount\": \"300.00\", \"when\": {\"dimensions\": "
								+ "[{\"dimension\": \"bedrooms\", \"atLeast\": 4, \"atMost\": 6}]}"),
						rule("BASE", "deep-windows", "\"amount\": \"80.00\", \"when\": {\"variants\": [\"deep\"], "
								+ "\"dimensions\": [{\"dimension\": \"extras\", \"includes\": \"windows\"}]}"),
						TO_CENTS));

		@Test
		void everyKindOfDimensionTest() {
			assertThat(price(BOOK, regular(Map.of("has_pets", flag(true)))).total()).isEqualTo(etb("550.00"));
			assertThat(price(BOOK, regular(Map.of("has_pets", flag(false)))).total()).isEqualTo(etb("500.00"));
			assertThat(price(BOOK, regular(Map.of("property_type", code("g_plus_1")))).total()).isEqualTo(etb("700.00"));
			assertThat(price(BOOK, regular(Map.of("property_type", code("apartment")))).total())
				.isEqualTo(etb("500.00"));
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(3)))).total()).isEqualTo(etb("500.00"));
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(4)))).total()).isEqualTo(etb("800.00"));
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(6)))).total()).isEqualTo(etb("800.00"));
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(7)))).total()).isEqualTo(etb("500.00"));
		}

		@Test
		void everyPartOfAConditionMustHold() {
			assertThat(price(BOOK, input("deep", Map.of("extras", codes("windows")))).total()).isEqualTo(etb("580.00"));
			assertThat(price(BOOK, regular(Map.of("extras", codes("windows")))).total()).isEqualTo(etb("500.00"));
			assertThat(price(BOOK, input("deep", Map.of("extras", codes("laundry")))).total()).isEqualTo(etb("500.00"));
		}

	}

	@Nested
	class Inputs {

		static final String BOOK = book("ETB", Map.of("bedrooms", "COUNT"), List.of(
				rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"150.00\""), TO_CENTS));

		@Test
		void aVariantTheBookDoesNotPriceIsRefused() {
			assertThatExceptionOfType(InvalidPriceInputException.class)
				.isThrownBy(() -> price(BOOK, input("express", Map.of())))
				.withMessageContaining("does not price variant 'express'");
		}

		@Test
		void aDimensionOfAnotherKindIsRefused() {
			assertThatExceptionOfType(InvalidPriceInputException.class)
				.isThrownBy(() -> price(BOOK, regular(Map.of("bedrooms", code("three")))))
				.withMessageContaining("'bedrooms' must be a COUNT");
		}

		@Test
		void dimensionsTheBookDoesNotReadAreIgnored() {
			assertThat(price(BOOK, regular(Map.of("bedrooms", count(1), "people", count(4)))).total())
				.isEqualTo(etb("150.00"));
		}

		@Test
		void aPriceTooLargeToStoreIsRefused() {
			assertThatExceptionOfType(InvalidPriceInputException.class)
				.isThrownBy(() -> price(BOOK, regular(Map.of("bedrooms", count(Long.MAX_VALUE)))))
				.withMessageContaining("largest amount");
		}

		@Test
		void theSameInputAlwaysGivesTheSamePrice() {
			PriceInput input = regular(Map.of("bedrooms", count(3)));

			assertThat(price(BOOK, input)).isEqualTo(price(BOOK, input));
		}

	}

}

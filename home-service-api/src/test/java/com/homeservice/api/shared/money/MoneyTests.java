package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTests {

	static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	static final CurrencyDefinition USD = new CurrencyDefinition("USD", 2);

	@Nested
	class Construction {

		@ParameterizedTest
		@ValueSource(strings = { "etb", "ET", "ETBB", "E1B", "" })
		void currencyMustBeThreeUpperCaseLetters(String code) {
			assertThatIllegalArgumentException().isThrownBy(() -> Money.of("1", code));
		}

		@Test
		void amountAndCurrencyAreRequired() {
			assertThatNullPointerException().isThrownBy(() -> Money.of((BigDecimal) null, "ETB"));
			assertThatNullPointerException().isThrownBy(() -> Money.of(BigDecimal.ONE, null));
		}

		@Test
		void aDecimalStringIsKeptExactly() {
			assertThat(Money.of("0.1", "ETB").amount()).isEqualTo(new BigDecimal("0.1"));
		}

		@Test
		void minorUnitsUseTheCurrencysExponent() {
			assertThat(Money.ofMinorUnits(125_000, ETB)).isEqualTo(Money.of("1250.00", "ETB"));
			assertThat(Money.ofMinorUnits(125_000, ETB).amount()).hasScaleOf(2);
			assertThat(Money.ofMinorUnits(85_000, UGX)).isEqualTo(Money.of("85000", "UGX"));
			assertThat(Money.ofMinorUnits(85_000, UGX).amount()).hasScaleOf(0);
		}

	}

	@Nested
	class Arithmetic {

		@Test
		void additionIsExactWhereFloatingPointIsNot() {
			assertThat(Money.of("0.1", "ETB").plus(Money.of("0.2", "ETB"))).isEqualTo(Money.of("0.3", "ETB"));
		}

		@Test
		void subtractionCanGoNegative() {
			Money result = Money.of("10.00", "ETB").minus(Money.of("12.50", "ETB"));

			assertThat(result).isEqualTo(Money.of("-2.50", "ETB"));
			assertThat(result.isNegative()).isTrue();
			assertThat(result.signum()).isEqualTo(-1);
			assertThat(result.negate()).isEqualTo(Money.of("2.50", "ETB"));
			assertThat(result.abs()).isEqualTo(Money.of("2.50", "ETB"));
		}

		@Test
		void multiplicationIsExactAndNeverRounds() {
			assertThat(Money.of("99.99", "ETB").multipliedBy(new BigDecimal("0.15")).amount()).isEqualTo("14.9985");
			assertThat(Money.of("85000", "UGX").multipliedBy(3)).isEqualTo(Money.of("255000", "UGX"));
		}

		@Test
		void largeAmountsStayExact() {
			Money large = Money.of("999999999999999.9999", "UGX");

			assertThat(large.plus(Money.of("0.0001", "UGX"))).isEqualTo(Money.of("1000000000000000", "UGX"));
			assertThat(Money.of("123456789012345678901234567890.12", "ETB").multipliedBy(1000).amount())
				.isEqualTo("123456789012345678901234567890120.00");
		}

		@Test
		void zeroIsNeitherPositiveNorNegative() {
			assertThat(Money.zero("UGX").isZero()).isTrue();
			assertThat(Money.zero("UGX").isPositive()).isFalse();
			assertThat(Money.zero("UGX").isNegative()).isFalse();
		}

		@Test
		void comparisonIsByValue() {
			assertThat(Money.of("10.5", "ETB").isGreaterThan(Money.of("10.49", "ETB"))).isTrue();
			assertThat(Money.of("-1", "ETB").isLessThan(Money.zero("ETB"))).isTrue();
			assertThat(Money.of("1.0", "ETB").compareTo(Money.of("1.00", "ETB"))).isZero();
		}

	}

	@Nested
	class CurrencyMismatch {

		@Test
		void combiningTwoCurrenciesThrows() {
			Money birr = Money.of("1", "ETB");
			Money shillings = Money.of("1", "UGX");

			assertThatThrownBy(() -> birr.plus(shillings)).isInstanceOf(CurrencyMismatchException.class)
				.hasMessage("Currency mismatch: expected ETB but got UGX");
			assertThatThrownBy(() -> birr.minus(shillings)).isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.compareTo(shillings)).isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.isGreaterThan(shillings)).isInstanceOf(CurrencyMismatchException.class);
		}

		@Test
		void usingAnotherCurrencysDefinitionOrRoundingThrows() {
			Money birr = Money.of("1", "ETB");

			assertThatThrownBy(() -> birr.isAlignedTo(USD)).isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.toCurrencyPrecision(USD)).isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.toMinorUnits(USD)).isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.round(MoneyRounding.toMinorUnit(USD, RoundingMode.HALF_UP)))
				.isInstanceOf(CurrencyMismatchException.class);
			assertThatThrownBy(() -> birr.dividedBy(BigDecimal.TWO, MoneyRounding.toMinorUnit(USD, RoundingMode.HALF_UP)))
				.isInstanceOf(CurrencyMismatchException.class);
		}

	}

	@Nested
	class Equality {

		@Test
		void scaleDoesNotMatter() {
			Money one = Money.of("1.0", "ETB");
			Money oneWithTwoDecimals = Money.of("1.00", "ETB");

			assertThat(one).isEqualTo(oneWithTwoDecimals);
			assertThat(one).hasSameHashCodeAs(oneWithTwoDecimals);
			assertThat(Set.of(Money.of("85000", "UGX"))).contains(Money.of("85000.0000", "UGX"));
			assertThat(Money.of("0.00", "ETB")).isEqualTo(Money.zero("ETB")).hasSameHashCodeAs(Money.zero("ETB"));
		}

		@Test
		void currencyDoes() {
			assertThat(Money.of("1", "ETB")).isNotEqualTo(Money.of("1", "USD"));
		}

		@Test
		void toStringKeepsTheScaleForDebugging() {
			assertThat(Money.of("1250.00", "ETB")).hasToString("ETB 1250.00");
			assertThat(Money.of("-0.5", "ETB")).hasToString("ETB -0.5");
		}

	}

	/** Design §10.6: precision follows the configured exponent. */
	@Nested
	class CurrencyPrecision {

		@ParameterizedTest
		@CsvSource({ "1250, 1250.00", "12.5, 12.50", "0, 0.00", "-3.1, -3.10", "1250.0000, 1250.00" })
		void birrAlwaysHasTwoDecimals(String amount, String expected) {
			assertThat(Money.of(amount, "ETB").toCurrencyPrecision(ETB).amount().toPlainString()).isEqualTo(expected);
		}

		@ParameterizedTest
		@CsvSource({ "85000, 85000", "85000.00, 85000", "85000.0000, 85000", "-500.0, -500", "0.00, 0" })
		void shillingsNeverHaveMinorUnits(String amount, String expected) {
			Money shillings = Money.of(amount, "UGX").toCurrencyPrecision(UGX);

			assertThat(shillings.amount().toPlainString()).isEqualTo(expected);
			assertThat(shillings.amount().scale()).isZero();
		}

		@ParameterizedTest
		@CsvSource({ "ETB, 12.345", "UGX, 85000.5", "UGX, 0.01" })
		void anAmountFinerThanTheExponentIsNotSilentlyRounded(String currency, String amount) {
			CurrencyDefinition definition = currency.equals("ETB") ? ETB : UGX;
			Money money = Money.of(amount, currency);

			assertThat(money.isAlignedTo(definition)).isFalse();
			assertThatThrownBy(() -> money.toCurrencyPrecision(definition)).isInstanceOf(ArithmeticException.class)
				.hasMessageContaining("round it first");
			assertThatThrownBy(() -> money.toMinorUnits(definition)).isInstanceOf(ArithmeticException.class);
		}

		@Test
		void requireAlignedPassesAlignedAmountsAndRefusesTheRest() {
			Money birr = Money.of("14.90", "ETB");

			assertThat(birr.requireAligned(ETB)).isSameAs(birr);
			assertThat(Money.of("85000", "UGX").requireAligned(UGX)).isEqualTo(Money.of("85000", "UGX"));
			assertThatThrownBy(() -> Money.of("14.9985", "ETB").requireAligned(ETB)).isInstanceOf(ArithmeticException.class);
			assertThatThrownBy(() -> Money.of("85000.5", "UGX").requireAligned(UGX)).isInstanceOf(ArithmeticException.class);
			assertThatThrownBy(() -> birr.requireAligned(UGX)).isInstanceOf(CurrencyMismatchException.class);
		}

		@Test
		void alignedAmountsConvertToMinorUnits() {
			assertThat(Money.of("1250.00", "ETB").isAlignedTo(ETB)).isTrue();
			assertThat(Money.of("1250.00", "ETB").toMinorUnits(ETB)).isEqualTo(125_000);
			assertThat(Money.of("-12.34", "ETB").toMinorUnits(ETB)).isEqualTo(-1234);
			assertThat(Money.of("85000.00", "UGX").isAlignedTo(UGX)).isTrue();
			assertThat(Money.of("85000", "UGX").toMinorUnits(UGX)).isEqualTo(85_000);
		}

	}

	@Nested
	class Rounding {

		@ParameterizedTest
		@CsvSource({ "12.345, HALF_UP, 12.35", "12.345, HALF_EVEN, 12.34", "12.345, FLOOR, 12.34",
				"12.341, CEILING, 12.35", "-12.345, HALF_UP, -12.35", "-12.345, FLOOR, -12.35",
				"-12.345, CEILING, -12.34", "-12.345, DOWN, -12.34", "12.3, HALF_UP, 12.30" })
		void birrToTheMinorUnit(String amount, RoundingMode mode, String expected) {
			Money rounded = Money.of(amount, "ETB").round(MoneyRounding.toMinorUnit(ETB, mode));

			assertThat(rounded.amount().toPlainString()).isEqualTo(expected);
		}

		@ParameterizedTest
		@CsvSource({ "1249.50, HALF_UP, 1250.00", "1249.50, HALF_EVEN, 1250.00", "1248.50, HALF_EVEN, 1248.00",
				"1249.99, FLOOR, 1249.00", "1249.01, CEILING, 1250.00", "-2.50, HALF_UP, -3.00", "-2.50, CEILING, -2.00",
				"-2.50, FLOOR, -3.00" })
		void birrToTheNearestWholeBirrKeepsTwoDecimals(String amount, RoundingMode mode, String expected) {
			Money rounded = Money.of(amount, "ETB").round(MoneyRounding.toIncrement(ETB, BigDecimal.ONE, mode));

			assertThat(rounded.amount().toPlainString()).isEqualTo(expected);
		}

		@ParameterizedTest
		@CsvSource({ "85050, HALF_UP, 85100", "85050, HALF_EVEN, 85000", "85150, HALF_EVEN, 85200",
				"85049, HALF_UP, 85000", "85001, CEILING, 85100", "85099, FLOOR, 85000", "85000.4, HALF_UP, 85000",
				"-85050, HALF_UP, -85100", "-85050, CEILING, -85000" })
		void shillingsToTheNearestHundredHaveNoMinorUnits(String amount, RoundingMode mode, String expected) {
			Money rounded = Money.of(amount, "UGX").round(MoneyRounding.toIncrement(UGX, new BigDecimal("100"), mode));

			assertThat(rounded.amount().toPlainString()).isEqualTo(expected);
			assertThat(rounded.amount().scale()).isZero();
		}

		@Test
		void shillingsToTheMinorUnitDropFractions() {
			Money rounded = Money.of("85000.5", "UGX").round(MoneyRounding.toMinorUnit(UGX, RoundingMode.HALF_UP));

			assertThat(rounded.amount().toPlainString()).isEqualTo("85001");
		}

		@Test
		void unnecessaryRoundingOnlyAcceptsAmountsAlreadyOnTheIncrement() {
			MoneyRounding exact = MoneyRounding.toIncrement(ETB, new BigDecimal("0.05"), RoundingMode.UNNECESSARY);

			assertThat(Money.of("10.15", "ETB").round(exact).amount().toPlainString()).isEqualTo("10.15");
			assertThatThrownBy(() -> Money.of("10.12", "ETB").round(exact)).isInstanceOf(ArithmeticException.class);
		}

		@Test
		void divisionRoundsTheQuotientOnce() {
			assertThat(Money.of("100.00", "ETB")
				.dividedBy(new BigDecimal("3"), MoneyRounding.toMinorUnit(ETB, RoundingMode.HALF_UP))
				.amount()
				.toPlainString()).isEqualTo("33.33");
			assertThat(Money.of("100000", "UGX")
				.dividedBy(new BigDecimal("3"), MoneyRounding.toIncrement(UGX, new BigDecimal("100"), RoundingMode.HALF_UP))
				.amount()
				.toPlainString()).isEqualTo("33300");
			assertThat(Money.of("-10.00", "ETB")
				.dividedBy(new BigDecimal("4"), MoneyRounding.toMinorUnit(ETB, RoundingMode.HALF_UP))
				.amount()
				.toPlainString()).isEqualTo("-2.50");
		}

		@Test
		void divisionByZeroThrows() {
			assertThatThrownBy(() -> Money.of("1", "ETB")
				.dividedBy(BigDecimal.ZERO, MoneyRounding.toMinorUnit(ETB, RoundingMode.HALF_UP)))
				.isInstanceOf(ArithmeticException.class);
		}

	}

}

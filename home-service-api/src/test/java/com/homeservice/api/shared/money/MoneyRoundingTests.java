package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyRoundingTests {

	static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	@Test
	void theMinorUnitFollowsTheExponent() {
		assertThat(MoneyRounding.toMinorUnit(ETB, RoundingMode.HALF_UP).increment()).isEqualByComparingTo("0.01");
		assertThat(MoneyRounding.toMinorUnit(UGX, RoundingMode.HALF_UP).increment()).isEqualByComparingTo("1");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-1", "-0.01" })
	void theIncrementMustBePositive(String increment) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> MoneyRounding.toIncrement(ETB, new BigDecimal(increment), RoundingMode.HALF_UP));
	}

	@Test
	void theIncrementCannotBeFinerThanTheCurrencysMinorUnit() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> MoneyRounding.toIncrement(ETB, new BigDecimal("0.001"), RoundingMode.HALF_UP))
			.withMessageContaining("finer than the minor unit of ETB");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> MoneyRounding.toIncrement(UGX, new BigDecimal("0.5"), RoundingMode.HALF_UP));
	}

	@Test
	void coarserIncrementsAreAllowed() {
		assertThat(MoneyRounding.toIncrement(ETB, new BigDecimal("0.05"), RoundingMode.HALF_UP).increment())
			.isEqualByComparingTo("0.05");
		assertThat(MoneyRounding.toIncrement(ETB, new BigDecimal("0.050"), RoundingMode.HALF_UP).increment())
			.isEqualByComparingTo("0.05");
		assertThat(MoneyRounding.toIncrement(UGX, new BigDecimal("100"), RoundingMode.HALF_UP).increment())
			.isEqualByComparingTo("100");
		assertThat(MoneyRounding.toIncrement(UGX, new BigDecimal("1E+2"), RoundingMode.HALF_UP).increment())
			.isEqualByComparingTo("100");
	}

	@Test
	void theSameIncrementWrittenDifferentlyIsTheSameRule() {
		assertThat(MoneyRounding.toIncrement(ETB, new BigDecimal("0.050"), RoundingMode.HALF_UP))
			.isEqualTo(MoneyRounding.toIncrement(ETB, new BigDecimal("0.05"), RoundingMode.HALF_UP));
		assertThat(MoneyRounding.toIncrement(UGX, new BigDecimal("1E+2"), RoundingMode.HALF_UP))
			.isEqualTo(MoneyRounding.toIncrement(UGX, new BigDecimal("100"), RoundingMode.HALF_UP));
		assertThat(MoneyRounding.toIncrement(UGX, new BigDecimal("1E+2"), RoundingMode.HALF_UP).increment())
			.hasScaleOf(0);
	}

	@Test
	void everyPartIsRequired() {
		assertThatNullPointerException()
			.isThrownBy(() -> new MoneyRounding(ETB, BigDecimal.ONE, null));
	}

}

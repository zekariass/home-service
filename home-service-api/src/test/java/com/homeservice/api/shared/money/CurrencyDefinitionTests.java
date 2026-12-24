package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CurrencyDefinitionTests {

	@ParameterizedTest
	@ValueSource(ints = { -1, 5 })
	void theExponentIsBetweenZeroAndFour(int exponent) {
		assertThatIllegalArgumentException().isThrownBy(() -> new CurrencyDefinition("ETB", exponent));
	}

	@ParameterizedTest
	@ValueSource(strings = { "etb", "ET", "ETBB" })
	void theCodeIsThreeUpperCaseLetters(String code) {
		assertThatIllegalArgumentException().isThrownBy(() -> new CurrencyDefinition(code, 2));
	}

	@Test
	void theMinorUnitIsTenToTheMinusExponent() {
		assertThat(new CurrencyDefinition("ETB", 2).minorUnit()).isEqualTo("0.01");
		assertThat(new CurrencyDefinition("UGX", 0).minorUnit()).isEqualTo("1");
		assertThat(new CurrencyDefinition("KWD", 3).minorUnit()).isEqualTo("0.001");
	}

	@Test
	void requireThrowsForAnUnconfiguredCurrency() {
		Map<String, CurrencyDefinition> table = Map.of("ETB", new CurrencyDefinition("ETB", 2));
		CurrencyDefinitions definitions = code -> Optional.ofNullable(table.get(code));

		assertThat(definitions.require("ETB").exponent()).isEqualTo(2);
		assertThatThrownBy(() -> definitions.require("XXX")).isInstanceOf(UnknownCurrencyException.class)
			.hasMessage("Currency is not configured: XXX");
	}

}

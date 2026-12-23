package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyAmountConverterTests {

	private final MoneyAmountConverter converter = new MoneyAmountConverter();

	@ParameterizedTest
	@ValueSource(strings = { "1250.50", "0.0001", "10.10000", "-999999999999999.9999", "85000" })
	void amountsTheColumnHoldsExactlyAreStoredUnchanged(String amount) {
		assertThat(converter.convertToDatabaseColumn(new BigDecimal(amount))).isEqualTo(new BigDecimal(amount));
	}

	@ParameterizedTest
	@ValueSource(strings = { "0.00001", "10.12345", "-1.00005" })
	void moreThanFourDecimalPlacesIsRejectedNotRounded(String amount) {
		assertThatIllegalArgumentException().isThrownBy(() -> converter.convertToDatabaseColumn(new BigDecimal(amount)))
			.withMessageContaining("more than 4 decimal places");
	}

	@Test
	void moreThanFifteenIntegerDigitsIsRejected() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> converter.convertToDatabaseColumn(new BigDecimal("1000000000000000")))
			.withMessageContaining("more than 15 integer digits");
	}

	@ParameterizedTest
	@CsvSource({ "1250.5000, 1250.5", "85000.0000, 85000", "0.0000, 0", "-12.3400, -12.34" })
	void loadedAmountsLoseTheColumnsTrailingZeros(String column, String expected) {
		BigDecimal loaded = converter.convertToEntityAttribute(new BigDecimal(column));

		assertThat(loaded.toPlainString()).isEqualTo(expected);
		assertThat(loaded.scale()).isNotNegative();
	}

	@Test
	void nullPassesThrough() {
		assertThat(converter.convertToDatabaseColumn(null)).isNull();
		assertThat(converter.convertToEntityAttribute(null)).isNull();
	}

}

package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;

class MoneyAmountTests {

	static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	@ParameterizedTest
	@CsvSource({ "ETB, 1250, 1250.00", "ETB, 1250.5, 1250.50", "ETB, -3.1, -3.10", "UGX, 85000.0000, 85000",
			"UGX, 0, 0" })
	void theAmountIsAStringAtTheCurrencysExponent(String currency, String amount, String expected) {
		CurrencyDefinition definition = currency.equals("ETB") ? ETB : UGX;

		assertThat(MoneyAmount.of(Money.of(amount, currency), definition))
			.isEqualTo(new MoneyAmount(expected, currency));
	}

	@Test
	void itSerialisesAsTwoStrings() {
		String json = JsonMapper.shared().writeValueAsString(MoneyAmount.of(Money.of("1250.5", "ETB"), ETB));

		assertThat(JsonMapper.shared().readValue(json, Map.class))
			.isEqualTo(Map.of("amount", "1250.50", "currency", "ETB"));
	}

	@Test
	void anUnalignedAmountHasNoWireForm() {
		assertThatThrownBy(() -> MoneyAmount.of(Money.of("85000.5", "UGX"), UGX)).isInstanceOf(ArithmeticException.class);
		assertThatThrownBy(() -> MoneyAmount.of(Money.of("14.9985", "ETB"), ETB)).isInstanceOf(ArithmeticException.class);
		assertThatThrownBy(() -> MoneyAmount.of(Money.of("1", "ETB"), UGX)).isInstanceOf(CurrencyMismatchException.class);
	}

	@Test
	void theWireFormConvertsBackToMoneyOnlyWhenAligned() {
		assertThat(new MoneyAmount("1250.50", "ETB").toMoney(ETB)).isEqualTo(Money.of("1250.5", "ETB"));
		assertThatThrownBy(() -> new MoneyAmount("85000.5", "UGX").toMoney(UGX)).isInstanceOf(ArithmeticException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "1,250.00", "1e3", "12.", ".5", "", "ETB 1" })
	void theAmountMustBeAPlainDecimal(String amount) {
		assertThatIllegalArgumentException().isThrownBy(() -> new MoneyAmount(amount, "ETB"));
	}

	/** Why responses never hold a Money: Jackson would expose its accessors and send a JSON number. */
	@Test
	void moneyItselfIsNotAWireFormat() {
		String json = JsonMapper.shared().writeValueAsString(Money.of("1250.50", "ETB"));

		assertThat(json).contains("\"amount\":1250.50").contains("zero");
	}

}

package com.homeservice.api.shared.money;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.homeservice.api.OpenApiContract;

import tools.jackson.databind.json.JsonMapper;

/** {@link MoneyAmount} serialises exactly as the contract's shared {@code MoneyAmount} schema says. */
class MoneyAmountContractTests {

	private final OpenApiContract contract = OpenApiContract.load();

	private final OpenApiContract.Node schema = contract.at("./modules/shared.yaml#/components/schemas/MoneyAmount");

	@Test
	void serialisedMoneyAmountsMatchTheSchema() {
		for (MoneyAmount amount : new MoneyAmount[] {
				MoneyAmount.of(Money.of("1250", "ETB"), new CurrencyDefinition("ETB", 2)),
				MoneyAmount.of(Money.of("-85000.00", "UGX"), new CurrencyDefinition("UGX", 0)) }) {
			Object json = JsonMapper.shared().readValue(JsonMapper.shared().writeValueAsString(amount), Object.class);

			assertThat(contract.violations(json, schema)).isEmpty();
		}
	}

	@Test
	void serialisedMoneyDoesNot() {
		Object json = JsonMapper.shared()
			.readValue(JsonMapper.shared().writeValueAsString(Money.of("1250.50", "ETB")), Object.class);

		assertThat(contract.violations(json, schema)).isNotEmpty();
	}

}

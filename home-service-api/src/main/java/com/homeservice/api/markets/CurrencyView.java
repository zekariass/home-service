package com.homeservice.api.markets;

import com.homeservice.api.shared.money.CurrencyDefinition;

/**
 * A configured currency.
 *
 * @param code ISO 4217 code, for example {@code ETB}
 * @param exponent decimal places, for example 2 for ETB and 0 for UGX
 * @param name English reference name
 */
public record CurrencyView(String code, int exponent, String name) {

	public CurrencyDefinition toDefinition() {
		return new CurrencyDefinition(code, exponent);
	}

}

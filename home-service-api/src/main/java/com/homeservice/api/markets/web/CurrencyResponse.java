package com.homeservice.api.markets.web;

import com.homeservice.api.markets.CurrencyView;

/** Contract schema {@code Currency}. */
record CurrencyResponse(String code, int exponent, String name) {

	static CurrencyResponse from(CurrencyView currency) {
		return new CurrencyResponse(currency.code(), currency.exponent(), currency.name());
	}

}

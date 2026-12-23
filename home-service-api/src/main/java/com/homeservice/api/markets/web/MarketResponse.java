package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.MarketView;

/**
 * Contract schema {@code Market}. The internal ID and the active flag are not exposed: clients
 * identify a market by its code, and the public API only serves active markets.
 */
record MarketResponse(String code, String name, CurrencyResponse defaultCurrency, List<LanguageResponse> languages,
		String timeZone) {

	static MarketResponse from(MarketView market) {
		return new MarketResponse(market.code(), market.name(), CurrencyResponse.from(market.defaultCurrency()),
				market.languages().stream().map(LanguageResponse::from).toList(), market.timeZone().getId());
	}

}

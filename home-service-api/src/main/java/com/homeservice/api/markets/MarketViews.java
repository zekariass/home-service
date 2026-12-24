package com.homeservice.api.markets;

import java.util.Objects;

import com.homeservice.api.markets.persistence.CityEntity;
import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;

/** Maps entities to the published view records. Entities never leave the module. */
final class MarketViews {

	private MarketViews() {
	}

	static MarketView of(MarketEntity market) {
		return new MarketView(Objects.requireNonNull(market.getId(), "id"), market.getCode(), market.getName(),
				of(market.getDefaultCurrency()), market.getLanguages().stream().map(MarketViews::of).toList(),
				market.getTimeZone(), market.isActive());
	}

	static CurrencyView of(CurrencyEntity currency) {
		return new CurrencyView(currency.getCode(), currency.getExponent(), currency.getName());
	}

	static LanguageView of(LanguageEntity language) {
		return new LanguageView(language.getCode(), language.getName(), language.getScript());
	}

	static CityView of(CityEntity city) {
		return new CityView(Objects.requireNonNull(city.getId(), "id"), Objects.requireNonNull(city.getMarketId(), "marketId"),
				city.getName(), city.getTimeZone(), city.isActive());
	}

}

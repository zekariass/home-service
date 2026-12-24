package com.homeservice.api.communications;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;

/**
 * The languages a market offers, from the markets module's published API, whatever the market's
 * status: a market being set up (inactive) is checked too. Only an ID that names no market gives
 * nothing, and callers then skip the check; the templates table's foreign key to
 * {@code market_languages} still holds for every market.
 */
final class MarketLanguages {

	private MarketLanguages() {
	}

	static Optional<Set<String>> of(MarketService markets, UUID marketId) {
		return markets.findMarket(marketId)
			.map(MarketView::languages)
			.map(languages -> languages.stream().map(LanguageView::code).collect(Collectors.toUnmodifiableSet()));
	}

}

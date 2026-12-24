package com.homeservice.api.communications;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;

/**
 * The languages a market offers, from the markets module's published API. Only active markets are
 * published there, so a market that is not active yet gives nothing, and callers skip the check;
 * the templates table's foreign key to {@code market_languages} still holds for every market.
 */
final class MarketLanguages {

	private MarketLanguages() {
	}

	static Optional<Set<String>> of(MarketService markets, UUID marketId) {
		return markets.findActiveMarkets()
			.stream()
			.filter(market -> market.id().equals(marketId))
			.findFirst()
			.map(MarketView::languages)
			.map(languages -> languages.stream().map(LanguageView::code).collect(Collectors.toUnmodifiableSet()));
	}

}

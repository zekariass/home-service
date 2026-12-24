package com.homeservice.api.ledger.payrules;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The currency a pay book of the current market must pay in: the market's default currency.
 * <p>
 * The markets module publishes markets with their currency only for active markets
 * ({@link MarketService#findActiveMarkets()}). For a market still being prepared (for example
 * Uganda today) the currency is not known here, so a draft's currency is not checked against it;
 * {@link PayRuleService} checks it again at every evaluation, and no work is paid in an inactive
 * market. A follow-up asks the markets module to publish the current market's view, active or not.
 */
@Component
class MarketCurrency {

	private final MarketService markets;

	MarketCurrency(MarketService markets) {
		this.markets = markets;
	}

	/**
	 * The current market's currency code, or {@code null} if the market is not active.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current
	 * market
	 */
	@Nullable String current() {
		UUID marketId = MarketScope.require();
		return this.markets.findActiveMarkets()
			.stream()
			.filter(market -> market.id().equals(marketId))
			.map(MarketView::defaultCurrency)
			.map(currency -> currency.code())
			.findFirst()
			.orElse(null);
	}

}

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
 * ({@link MarketService#findActiveMarkets()}), so for a market that is not active (still being
 * prepared, like Uganda today, or closed) the currency cannot be confirmed here. Both users fail
 * closed then: the pay-book validator refuses a draft with the problem "market currency not
 * available (market not active)", and {@link PayRuleService} refuses to evaluate or preview with
 * {@link MarketCurrencyUnavailableException}. A follow-up asks the markets module to publish the
 * current market's view, active or not; then pay books can be prepared for a market being set up.
 * <p>
 * It reads the active markets on every call; the same follow-up replaces that with a lookup of
 * one market.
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

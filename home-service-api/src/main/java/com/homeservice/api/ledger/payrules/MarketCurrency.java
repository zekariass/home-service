package com.homeservice.api.ledger.payrules;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.MarketService;

/**
 * The currency a pay book of the current market must pay in: the market's default currency.
 * <p>
 * It reads the current market whatever its status ({@link MarketService#currentMarket()}), so a
 * market that is not active (still being prepared, like Uganda today, or closed) has its currency
 * confirmed too: pay books can be prepared for a market being set up, and work done before a
 * market closed is still checked against its currency. Whether pay may be evaluated in a market
 * that is not active is a separate question, asked at {@link PayRuleService} (an OPEN-QUESTION
 * there): this class only reads the currency.
 */
@Component
class MarketCurrency {

	private final MarketService markets;

	MarketCurrency(MarketService markets) {
		this.markets = markets;
	}

	/**
	 * The current market's currency code, active or not.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current
	 * market
	 * @throws IllegalStateException if the current market's ID names no market. That is a fault in
	 * the caller, not in its request, so it stays a server error: an API request's market comes
	 * from its account or from an {@code X-Market} code the market lookup found, and a job or
	 * listener enters the market ID it stored.
	 */
	String current() {
		return this.markets.currentMarket().defaultCurrency().code();
	}

}

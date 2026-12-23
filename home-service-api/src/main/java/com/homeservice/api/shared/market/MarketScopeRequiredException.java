package com.homeservice.api.shared.market;

/**
 * Market-scoped work ran without a current market, for example an insert of a market-scoped
 * entity outside any {@link MarketScope}. This is a programming error, not a client error.
 */
public class MarketScopeRequiredException extends IllegalStateException {

	public MarketScopeRequiredException() {
		super("No current market: run market-scoped work inside MarketScope.run or MarketScope.call");
	}

}

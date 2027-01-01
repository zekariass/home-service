package com.homeservice.api.markets;

/**
 * A market's own lifecycle (markets.yaml, MARKET STATUS): DRAFT while it is set up, LIVE once the
 * owner approved its go-live. LIVE is final. Stored as the market's {@code active} flag.
 */
public enum MarketStatus {

	DRAFT, LIVE;

	static MarketStatus of(boolean active) {
		return active ? LIVE : DRAFT;
	}

}

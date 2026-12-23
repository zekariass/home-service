package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.MarketView;

/**
 * Contract schema {@code MarketList}. Lists are wrapped in an object so that paging or other
 * metadata can be added later without a breaking change.
 */
record MarketListResponse(List<MarketResponse> items) {

	static MarketListResponse from(List<MarketView> markets) {
		return new MarketListResponse(markets.stream().map(MarketResponse::from).toList());
	}

}

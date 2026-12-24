package com.homeservice.api.markets.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Public, read-only market reference data. Unknown or inactive market codes are answered with a
 * 404 problem ({@code MarketNotFoundException}).
 */
@RestController
@RequestMapping("/api/v1/markets")
class MarketController {

	private final MarketService markets;

	MarketController(MarketService markets) {
		this.markets = markets;
	}

	@GetMapping
	MarketListResponse listMarkets() {
		return MarketListResponse.from(markets.findActiveMarkets());
	}

	@GetMapping("/{code}")
	MarketResponse getMarket(@PathVariable String code) {
		return MarketResponse.from(markets.getActiveMarket(code));
	}

	/**
	 * The path names the market, so this entry point enters its scope (before the service's
	 * transaction starts) instead of using the request's {@code X-Market} header.
	 */
	@GetMapping("/{code}/cities")
	CityListResponse listCities(@PathVariable String code) {
		UUID marketId = markets.getActiveMarket(code).id();
		return CityListResponse.from(MarketScope.call(marketId, markets::findActiveCities));
	}

}

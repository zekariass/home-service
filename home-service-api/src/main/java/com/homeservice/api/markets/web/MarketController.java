package com.homeservice.api.markets.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.markets.MarketService;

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

	@GetMapping("/{code}/cities")
	CityListResponse listCities(@PathVariable String code) {
		return CityListResponse.from(markets.findActiveCities(code));
	}

}

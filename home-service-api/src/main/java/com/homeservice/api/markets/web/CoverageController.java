package com.homeservice.api.markets.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;

/** Public coverage check: does an active market serve a point, and in which zones. */
@RestController
@RequestMapping("/api/v1/markets")
class CoverageController {

	private final MarketService markets;

	private final CoverageService coverage;

	CoverageController(MarketService markets, CoverageService coverage) {
		this.markets = markets;
		this.coverage = coverage;
	}

	/** Out-of-range coordinates are answered with a 400 problem ({@code InvalidGeoPointException}). */
	@GetMapping("/{code}/coverage")
	CoverageResponse coverage(@PathVariable String code, @RequestParam double latitude, @RequestParam double longitude) {
		UUID marketId = markets.getActiveMarket(code).id();
		GeoPoint point = new GeoPoint(latitude, longitude);
		return CoverageResponse.from(MarketScope.call(marketId, () -> coverage.findZonesCovering(point)));
	}

}

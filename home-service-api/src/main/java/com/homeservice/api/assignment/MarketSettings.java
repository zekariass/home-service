package com.homeservice.api.assignment;

import java.time.ZoneId;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;

/** The current market's assignment settings ({@link AssignmentProperties}) and time zone. */
@Component
class MarketSettings {

	private final AssignmentProperties properties;

	private final MarketService markets;

	MarketSettings(AssignmentProperties properties, MarketService markets) {
		this.properties = properties;
		this.markets = markets;
	}

	/** The current market's settings, with its time zone (the zone of work-limit days and weeks, Q5). */
	Current current() {
		MarketView market = this.markets.currentMarket();
		return new Current(market.code(), market.timeZone(), this.properties.market(market.code()));
	}

	String enhancedRiskTierCode() {
		return this.properties.enhancedRiskTierCode();
	}

	record Current(String code, ZoneId timeZone, AssignmentProperties.Market settings) {

	}

}

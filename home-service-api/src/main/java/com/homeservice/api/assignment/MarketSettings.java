package com.homeservice.api.assignment;

import java.time.ZoneId;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.money.CurrencyDefinition;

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
		return new Current(market.code(), market.timeZone(), market.defaultCurrency().toDefinition(),
				this.properties.market(market.code()));
	}

	/**
	 * Whether a visit of this recorded tier, for a service whose current catalogue tier is
	 * {@code currentTierCode}, needs a recorded meet-and-greet: unless both are exempt (fail-closed,
	 * {@link AssignmentProperties#meetAndGreetExemptRiskTierCodes}).
	 */
	boolean needsMeetAndGreet(String recordedTierCode, String currentTierCode) {
		Set<String> exempt = this.properties.meetAndGreetExemptRiskTierCodes();
		return !exempt.contains(recordedTierCode) || !exempt.contains(currentTierCode);
	}

	/** @param currency the market's currency, which providers' pay is in */
	record Current(String code, ZoneId timeZone, CurrencyDefinition currency, AssignmentProperties.Market settings) {

	}

}

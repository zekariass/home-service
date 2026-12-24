package com.homeservice.api.markets;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketLookup;

/** Market codes to IDs from the {@code markets} table, for the request market filter. */
@Component
class DatabaseMarketLookup implements MarketLookup {

	private final MarketRepository markets;

	DatabaseMarketLookup(MarketRepository markets) {
		this.markets = markets;
	}

	@Override
	public Optional<UUID> findMarketId(String code) {
		return markets.findIdByCode(code);
	}

}

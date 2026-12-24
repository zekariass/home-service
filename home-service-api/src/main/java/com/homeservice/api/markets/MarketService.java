package com.homeservice.api.markets;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.persistence.CityRepository;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The markets module's published API: read access to market configuration. Returns view records,
 * never entities.
 */
@Service
public class MarketService {

	private final MarketRepository markets;

	private final CityRepository cities;

	MarketService(MarketRepository markets, CityRepository cities) {
		this.markets = markets;
		this.cities = cities;
	}

	/** Active markets, ordered by code. */
	@Transactional(readOnly = true)
	public List<MarketView> findActiveMarkets() {
		return markets.findByActiveTrueOrderByCode().stream().map(MarketViews::of).toList();
	}

	/**
	 * The active market with this code.
	 * @throws MarketNotFoundException if no active market has the code
	 */
	@Transactional(readOnly = true)
	public MarketView getActiveMarket(String code) {
		return markets.findByCodeAndActiveTrue(code).map(MarketViews::of)
			.orElseThrow(() -> new MarketNotFoundException(code));
	}

	/**
	 * Active cities of the current market, ordered by name.
	 * <p>
	 * Like every published service method, it works in the caller's {@link MarketScope} and never
	 * enters one itself: the entry point (the request filter, a controller whose path names the
	 * market, a job, a test) sets the market before the transaction starts.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current
	 * market
	 */
	@Transactional(readOnly = true)
	public List<CityView> findActiveCities() {
		MarketScope.require();
		return cities.findByActiveTrueOrderByName().stream().map(MarketViews::of).toList();
	}

}

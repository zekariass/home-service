package com.homeservice.api.markets;

import java.util.List;
import java.util.UUID;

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
	 * Active cities of the active market with this code, ordered by name.
	 * <p>
	 * Cities are market-scoped, so the query runs inside that market's {@link MarketScope}. The
	 * method is deliberately not {@code @Transactional}: the scope has to be entered before the
	 * session opens, and the repository call opens its own.
	 * @throws MarketNotFoundException if no active market has the code
	 */
	public List<CityView> findActiveCities(String marketCode) {
		UUID marketId = markets.findActiveIdByCode(marketCode).orElseThrow(() -> new MarketNotFoundException(marketCode));
		return MarketScope.call(marketId,
				() -> cities.findByActiveTrueOrderByName().stream().map(MarketViews::of).toList());
	}

}

package com.homeservice.api.markets;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.persistence.AddressFieldRepository;
import com.homeservice.api.markets.persistence.CityRepository;
import com.homeservice.api.markets.persistence.IdTypeRepository;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.markets.persistence.SubCityRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The markets module's published API: read access to market configuration. Returns view records,
 * never entities.
 */
@Service
public class MarketService {

	private final MarketRepository markets;

	private final CityRepository cities;

	private final SubCityRepository subCities;

	private final AddressFieldRepository addressFields;

	private final IdTypeRepository idTypes;

	MarketService(MarketRepository markets, CityRepository cities, SubCityRepository subCities,
			AddressFieldRepository addressFields, IdTypeRepository idTypes) {
		this.markets = markets;
		this.cities = cities;
		this.subCities = subCities;
		this.addressFields = addressFields;
		this.idTypes = idTypes;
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
	 * The market with this ID, whatever its status: a market being set up (inactive) is found too,
	 * so callers can read its currency and languages while they validate its configuration. Check
	 * {@link MarketView#active()} where only a live market will do.
	 * <p>
	 * Markets are platform reference data, not market-scoped, so this works with or without a
	 * current market.
	 */
	@Transactional(readOnly = true)
	public Optional<MarketView> findMarket(UUID marketId) {
		return markets.findWithConfigurationById(marketId).map(MarketViews::of);
	}

	/**
	 * The current market, whatever its status (active or being set up).
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current
	 * market
	 * @throws IllegalStateException if the current market's ID names no market, which only a
	 * caller that entered the scope with a wrong ID can cause
	 */
	@Transactional(readOnly = true)
	public MarketView currentMarket() {
		UUID marketId = MarketScope.require();
		return markets.findWithConfigurationById(marketId).map(MarketViews::of)
			.orElseThrow(() -> new IllegalStateException("The current market " + marketId + " does not exist"));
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

	/**
	 * Active sub-cities of an active city of the current market, ordered by name.
	 * @throws CityNotFoundException if the current market has no active city with this ID
	 */
	@Transactional(readOnly = true)
	public List<SubCityView> findActiveSubCities(UUID cityId) {
		MarketScope.require();
		if (!cities.existsByIdAndActiveTrue(cityId)) {
			throw new CityNotFoundException(cityId);
		}
		return subCities.findByCityIdAndActiveTrueOrderByName(cityId).stream().map(MarketViews::of).toList();
	}

	/** The current market's address schema: its address fields in display order. */
	@Transactional(readOnly = true)
	public AddressSchemaView getAddressSchema() {
		MarketScope.require();
		return new AddressSchemaView(addressFields.findAllByOrderBySortOrder().stream().map(MarketViews::of).toList());
	}

	/** The identity document types the current market accepts, in display order. */
	@Transactional(readOnly = true)
	public List<IdTypeView> findActiveIdTypes() {
		MarketScope.require();
		return idTypes.findByActiveTrueOrderBySortOrder().stream().map(MarketViews::of).toList();
	}

}

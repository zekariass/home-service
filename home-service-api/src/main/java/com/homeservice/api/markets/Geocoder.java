package com.homeservice.api.markets;

import java.util.List;
import java.util.Optional;

/**
 * Published port for maps and geocoding (Design §13.4 item 4, §15.6): turning a search text into
 * places and a map pin into a description, within the current market.
 * <p>
 * OPEN-QUESTION (P0.13 PR, "geocoding"; Plan §3 decision D4): the maps and geocoding provider is
 * not chosen. The only adapter is the fake in {@code markets.geocoding}, selected with
 * {@code home-service.markets.geocoding.provider=fake} in the local and test profiles; staging and
 * production refuse to start until the real adapter exists. Callers must cope with "no result",
 * which is what the fake returns.
 */
public interface Geocoder {

	/**
	 * Places matching a search text in the current market, best first.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	List<GeocodedPlace> search(String query);

	/**
	 * A description of the place at a point in the current market, if the provider has one.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	Optional<GeocodedPlace> reverse(GeoPoint point);

}

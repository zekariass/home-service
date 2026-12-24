package com.homeservice.api.markets.geocoding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.GeocodedPlace;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/** The fake geocoding adapter used until decision D4: it only knows what it is told, per market. */
class FakeGeocoderTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final GeocodedPlace EXAMPLE = new GeocodedPlace("Example Square (fake)", new GeoPoint(9.01, 38.76));

	private final FakeGeocoder geocoder = new FakeGeocoder();

	@Test
	void knowsNothingUntilToldSoItNeverInventsAPlace() {
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.search("square"))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.reverse(EXAMPLE.point()))).isEmpty();
	}

	@Test
	void findsRegisteredPlacesInTheirMarketOnly() {
		MarketScope.run(ETHIOPIA, () -> geocoder.register(EXAMPLE));

		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.search("SQUARE"))).containsExactly(EXAMPLE);
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.search(" "))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.reverse(new GeoPoint(9.01, 38.76)))).contains(EXAMPLE);
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.reverse(new GeoPoint(9.02, 38.76)))).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> geocoder.search("square"))).isEmpty();

		geocoder.clear();
		assertThat(MarketScope.call(ETHIOPIA, () -> geocoder.search("square"))).isEmpty();
	}

	@Test
	void needsACurrentMarket() {
		assertThatThrownBy(() -> geocoder.search("square")).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> geocoder.register(EXAMPLE)).isInstanceOf(MarketScopeRequiredException.class);
	}

}

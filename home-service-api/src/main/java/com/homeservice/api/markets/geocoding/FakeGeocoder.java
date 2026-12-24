package com.homeservice.api.markets.geocoding;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.GeocodedPlace;
import com.homeservice.api.markets.Geocoder;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The fake {@link Geocoder}: an in-memory list of places per market, empty until a test (or a
 * local developer) {@link #register registers} some. Search matches a case-insensitive part of
 * the label; reverse geocoding returns the registered place at exactly that point.
 * <p>
 * OPEN-QUESTION (P0.13 PR, "geocoding"; decision D4): it is the only adapter until the maps and
 * geocoding provider is chosen, in every profile. It never calls out and never invents a place,
 * so production behaves as "no geocoding results" rather than giving wrong ones.
 */
@Component
public class FakeGeocoder implements Geocoder {

	private final Map<UUID, List<GeocodedPlace>> places = new ConcurrentHashMap<>();

	/** Makes the place known in the current market. */
	public void register(GeocodedPlace place) {
		places.computeIfAbsent(MarketScope.require(), market -> new CopyOnWriteArrayList<>()).add(place);
	}

	/** Forgets every registered place, in every market. */
	public void clear() {
		places.clear();
	}

	@Override
	public List<GeocodedPlace> search(String query) {
		String needle = query.strip().toLowerCase(Locale.ROOT);
		if (needle.isEmpty()) {
			return List.of();
		}
		return inCurrentMarket().stream()
			.filter(place -> place.label().toLowerCase(Locale.ROOT).contains(needle))
			.toList();
	}

	@Override
	public Optional<GeocodedPlace> reverse(GeoPoint point) {
		return inCurrentMarket().stream().filter(place -> place.point().equals(point)).findFirst();
	}

	private List<GeocodedPlace> inCurrentMarket() {
		return places.getOrDefault(MarketScope.require(), List.of());
	}

}

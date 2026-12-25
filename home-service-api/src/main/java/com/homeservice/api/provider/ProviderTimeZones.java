package com.homeservice.api.provider;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.markets.CityView;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.MarketService;

/**
 * The time zone of a provider's city (provider.yaml: availability is "in the provider's time
 * zone"): the zone of the city whose coverage zone the home location falls in, or the market's
 * zone when the record has no home zone or that city is no longer active. Works in the caller's
 * market scope.
 */
@Component
class ProviderTimeZones {

	private final CoverageService coverage;

	private final MarketService markets;

	ProviderTimeZones(CoverageService coverage, MarketService markets) {
		this.coverage = coverage;
		this.markets = markets;
	}

	/** The zone of a provider with this home zone. */
	ZoneId of(@Nullable UUID homeZoneId) {
		return resolver().of(homeZoneId);
	}

	/** A resolver for many providers, reading the market's zones and cities once. */
	Resolver resolver() {
		Map<UUID, ZoneId> cityZones = this.markets.findActiveCities()
			.stream()
			.collect(Collectors.toMap(CityView::id, CityView::timeZone));
		Map<UUID, ZoneId> zoneZones = new HashMap<>();
		for (CoverageZoneView zone : this.coverage.findActiveZones()) {
			ZoneId cityZone = cityZones.get(zone.cityId());
			if (cityZone != null) {
				zoneZones.put(zone.id(), cityZone);
			}
		}
		return new Resolver(zoneZones, this.markets.currentMarket().timeZone());
	}

	record Resolver(Map<UUID, ZoneId> byCoverageZone, ZoneId marketZone) {

		ZoneId of(@Nullable UUID homeZoneId) {
			return (homeZoneId == null) ? this.marketZone : this.byCoverageZone.getOrDefault(homeZoneId, this.marketZone);
		}

	}

}

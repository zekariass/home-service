package com.homeservice.api.markets.web;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.markets.CoverageZoneView;

/** Contract schema {@code CoverageZone}. */
record CoverageZoneResponse(UUID id, UUID cityId, String name, boolean illustrative,
		List<LocalizedNameResponse> names) {

	static CoverageZoneResponse from(CoverageZoneView zone) {
		return new CoverageZoneResponse(zone.id(), zone.cityId(), zone.name(), zone.illustrative(),
				LocalizedNameResponse.from(zone.names()));
	}

}

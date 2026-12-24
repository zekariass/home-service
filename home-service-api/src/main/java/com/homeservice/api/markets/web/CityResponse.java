package com.homeservice.api.markets.web;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.markets.CityView;

/** Contract schema {@code City}. */
record CityResponse(UUID id, String name, String timeZone, List<LocalizedNameResponse> names) {

	static CityResponse from(CityView city) {
		return new CityResponse(city.id(), city.name(), city.timeZone().getId(), LocalizedNameResponse.from(city.names()));
	}

}

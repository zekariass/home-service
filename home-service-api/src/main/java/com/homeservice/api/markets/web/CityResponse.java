package com.homeservice.api.markets.web;

import java.util.UUID;

import com.homeservice.api.markets.CityView;

/** Contract schema {@code City}. */
record CityResponse(UUID id, String name, String timeZone) {

	static CityResponse from(CityView city) {
		return new CityResponse(city.id(), city.name(), city.timeZone().getId());
	}

}

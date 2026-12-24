package com.homeservice.api.markets.web;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.markets.SubCityView;

/** Contract schema {@code SubCity}. */
record SubCityResponse(UUID id, String name, List<LocalizedNameResponse> names) {

	static SubCityResponse from(SubCityView subCity) {
		return new SubCityResponse(subCity.id(), subCity.name(), LocalizedNameResponse.from(subCity.names()));
	}

}

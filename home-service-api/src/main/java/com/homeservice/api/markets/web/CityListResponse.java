package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.CityView;

/** Contract schema {@code CityList}. */
record CityListResponse(List<CityResponse> items) {

	static CityListResponse from(List<CityView> cities) {
		return new CityListResponse(cities.stream().map(CityResponse::from).toList());
	}

}

package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.SubCityView;

/** Contract schema {@code SubCityList}. */
record SubCityListResponse(List<SubCityResponse> items) {

	static SubCityListResponse from(List<SubCityView> subCities) {
		return new SubCityListResponse(subCities.stream().map(SubCityResponse::from).toList());
	}

}

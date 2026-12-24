package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.CoverageZoneView;

/** Contract schema {@code Coverage}: whether the market serves a point, and the zones that cover it. */
record CoverageResponse(boolean covered, List<CoverageZoneResponse> zones) {

	static CoverageResponse from(List<CoverageZoneView> zones) {
		return new CoverageResponse(!zones.isEmpty(), zones.stream().map(CoverageZoneResponse::from).toList());
	}

}

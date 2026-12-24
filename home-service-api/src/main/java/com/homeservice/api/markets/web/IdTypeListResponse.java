package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.IdTypeView;

/** Contract schema {@code IdTypeList}. */
record IdTypeListResponse(List<IdTypeResponse> items) {

	static IdTypeListResponse from(List<IdTypeView> idTypes) {
		return new IdTypeListResponse(idTypes.stream().map(IdTypeResponse::from).toList());
	}

}

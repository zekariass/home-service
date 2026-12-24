package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.IdTypeView;

/** Contract schema {@code IdType}. */
record IdTypeResponse(String code, List<LocalizedNameResponse> names) {

	static IdTypeResponse from(IdTypeView idType) {
		return new IdTypeResponse(idType.code(), LocalizedNameResponse.from(idType.names()));
	}

}

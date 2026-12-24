package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.AddressSchemaView;

/** Contract schema {@code AddressSchema}. */
record AddressSchemaResponse(List<AddressFieldResponse> fields) {

	static AddressSchemaResponse from(AddressSchemaView schema) {
		return new AddressSchemaResponse(schema.fields().stream().map(AddressFieldResponse::from).toList());
	}

}

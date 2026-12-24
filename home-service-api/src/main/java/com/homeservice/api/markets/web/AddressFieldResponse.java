package com.homeservice.api.markets.web;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.AddressFieldView;
import com.homeservice.api.markets.AddressInputType;

/**
 * Contract schema {@code AddressField}. {@code inputType} is the enum itself, so its JSON value is the
 * constant's name and the derived OpenAPI document lists the contract's enum values.
 */
record AddressFieldResponse(String key, AddressInputType inputType, boolean required, @Nullable Integer maxLength,
		List<LocalizedNameResponse> labels) {

	static AddressFieldResponse from(AddressFieldView field) {
		return new AddressFieldResponse(field.key(), field.inputType(), field.required(), field.maxLength(),
				LocalizedNameResponse.from(field.labels()));
	}

}

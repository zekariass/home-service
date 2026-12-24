package com.homeservice.api.markets.web;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.AddressFieldView;

/** Contract schema {@code AddressField}. */
record AddressFieldResponse(String key, String inputType, boolean required, @Nullable Integer maxLength,
		List<LocalizedNameResponse> labels) {

	static AddressFieldResponse from(AddressFieldView field) {
		return new AddressFieldResponse(field.key(), field.inputType().name(), field.required(), field.maxLength(),
				LocalizedNameResponse.from(field.labels()));
	}

}

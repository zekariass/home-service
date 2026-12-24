package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.LocalizedName;

/** Contract schema {@code LocalizedName}. */
record LocalizedNameResponse(String language, String text) {

	static LocalizedNameResponse from(LocalizedName name) {
		return new LocalizedNameResponse(name.languageCode(), name.name());
	}

	static List<LocalizedNameResponse> from(List<LocalizedName> names) {
		return names.stream().map(LocalizedNameResponse::from).toList();
	}

}

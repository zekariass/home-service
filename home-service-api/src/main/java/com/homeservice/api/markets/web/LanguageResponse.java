package com.homeservice.api.markets.web;

import com.homeservice.api.markets.LanguageView;

/** Contract schema {@code Language}. */
record LanguageResponse(String code, String name, String script) {

	static LanguageResponse from(LanguageView language) {
		return new LanguageResponse(language.code(), language.name(), language.script());
	}

}

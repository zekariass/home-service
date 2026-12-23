package com.homeservice.api.shared.market;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The request's market header does not name a known market. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The " + MarketScopeFilter.HEADER
		+ " header does not name a known market.")
class UnknownMarketException extends RuntimeException {

	UnknownMarketException() {
		super("Unknown market in the " + MarketScopeFilter.HEADER + " header");
	}

}

package com.homeservice.api.communications.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The request names no market. Preferences are kept per market, and until P0.12 gives the market
 * of the signed-in user, it comes from the provisional {@code X-Market} header. The API answers 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request must name a market.")
class MarketRequiredException extends RuntimeException {

	MarketRequiredException() {
		super("No market: send the X-Market header");
	}

}

package com.homeservice.api.identity.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** An operation that acts in a market was called without one. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The X-Market header is required.")
class MarketHeaderRequiredException extends RuntimeException {

	MarketHeaderRequiredException() {
		super("The X-Market header is required");
	}

}

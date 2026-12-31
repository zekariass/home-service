package com.homeservice.api.promotions.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A staff promotions operation was called without the X-Market header. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The X-Market header is required.")
class PromotionsMarketHeaderRequiredException extends RuntimeException {

	PromotionsMarketHeaderRequiredException() {
		super("The X-Market header is required");
	}

}

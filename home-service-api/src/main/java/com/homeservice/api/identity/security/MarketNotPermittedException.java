package com.homeservice.api.identity.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A customer or provider named a market other than their account's. Answered with 403. */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "The signed-in user cannot act in this market.")
class MarketNotPermittedException extends RuntimeException {

	MarketNotPermittedException() {
		super("The X-Market header names a market other than the signed-in user's");
	}

}

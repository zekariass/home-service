package com.homeservice.api.markets.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A market set-up request that does not match its schema, a missing or malformed Idempotency-Key,
 * or an X-Market header naming another market than the path (markets.yaml). Answered with 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request does not match its schema.")
class BadMarketSetupRequestException extends RuntimeException {

	BadMarketSetupRequestException() {
		super("The request does not match its schema");
	}

}

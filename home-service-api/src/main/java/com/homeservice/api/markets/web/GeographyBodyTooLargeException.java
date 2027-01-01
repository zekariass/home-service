package com.homeservice.api.markets.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A city, sub-city or coverage zone write whose body is longer than
 * {@link GeographyWebConfiguration#MAX_BODY_BYTES}, or does not declare its length (markets.yaml
 * MarketSetupTooLarge). Answered with 413 before the body is read.
 */
@ResponseStatus(code = HttpStatus.CONTENT_TOO_LARGE, reason = "The request body is too large.")
class GeographyBodyTooLargeException extends RuntimeException {

	GeographyBodyTooLargeException() {
		super("The geography request body is too large");
	}

}

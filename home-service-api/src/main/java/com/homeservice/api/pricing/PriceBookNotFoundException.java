package com.homeservice.api.pricing;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The service has no price book version that can be used here: none in effect, or the version
 * asked for does not exist in the current market, belongs to another service, or was never
 * published.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The service has no such price book.")
public class PriceBookNotFoundException extends RuntimeException {

	public PriceBookNotFoundException(String message) {
		super(message);
	}

}

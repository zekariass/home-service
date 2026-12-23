package com.homeservice.api.markets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No active market has the requested code. The API answers 404 with a problem-details body, via
 * the shared exception handler and the {@link ResponseStatus} annotation.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No active market has this code.")
public class MarketNotFoundException extends RuntimeException {

	public MarketNotFoundException(String code) {
		super("No active market with code " + code);
	}

}

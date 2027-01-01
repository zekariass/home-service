package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No provider with this ID in the current market (404, as in provider.yaml). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No provider record with this ID in this market.")
public class EarningProviderNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public EarningProviderNotFoundException() {
		super("No provider with this ID in the current market");
	}

}

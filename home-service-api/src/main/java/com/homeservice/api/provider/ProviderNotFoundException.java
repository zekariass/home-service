package com.homeservice.api.provider;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No provider record with this ID in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No provider record with this ID in this market.")
public class ProviderNotFoundException extends RuntimeException {

	public ProviderNotFoundException(UUID providerId) {
		super("No provider record " + providerId);
	}

	public ProviderNotFoundException(String message) {
		super(message);
	}

}

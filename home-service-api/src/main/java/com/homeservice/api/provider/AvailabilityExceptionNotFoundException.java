package com.homeservice.api.provider;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No availability exception with this ID for this provider record in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No availability exception with this ID.")
public class AvailabilityExceptionNotFoundException extends RuntimeException {

	public AvailabilityExceptionNotFoundException(UUID exceptionId) {
		super("No availability exception " + exceptionId);
	}

}

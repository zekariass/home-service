package com.homeservice.api.catalogue;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no (active) service with the requested code. Answered with 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no active service with this code.")
public class ServiceNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ServiceNotFoundException(String code) {
		super("No service with code " + code);
	}

}

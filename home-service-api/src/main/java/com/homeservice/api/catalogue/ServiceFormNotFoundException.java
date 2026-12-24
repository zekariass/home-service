package com.homeservice.api.catalogue;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The service has no form version in effect, or not the requested one (or it was never
 * published). Answered with 404.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The service has no such form.")
public class ServiceFormNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ServiceFormNotFoundException(String message) {
		super(message);
	}

}

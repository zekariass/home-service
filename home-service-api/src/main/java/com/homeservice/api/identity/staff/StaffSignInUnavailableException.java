package com.homeservice.api.identity.staff;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No staff identity provider is configured (open decision D5). Answered with 503. */
@ResponseStatus(code = HttpStatus.SERVICE_UNAVAILABLE, reason = "Staff sign-in is not available yet.")
public class StaffSignInUnavailableException extends RuntimeException {

	public StaffSignInUnavailableException() {
		super("No staff identity provider is configured (decision D5)");
	}

}

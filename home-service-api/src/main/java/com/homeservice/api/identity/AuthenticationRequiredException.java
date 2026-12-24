package com.homeservice.api.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The request needs a valid access token and has none. Answered with 401. */
@ResponseStatus(code = HttpStatus.UNAUTHORIZED, reason = "Authentication is required.")
public class AuthenticationRequiredException extends RuntimeException {

	public AuthenticationRequiredException() {
		super("Authentication is required");
	}

}

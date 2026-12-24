package com.homeservice.api.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The signed-in principal may not do this at all, for example a customer calling a staff
 * operation. Answered with 403.
 */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "The signed-in user is not allowed to do this.")
public class AccessNotPermittedException extends RuntimeException {

	public AccessNotPermittedException() {
		super("Access not permitted");
	}

}

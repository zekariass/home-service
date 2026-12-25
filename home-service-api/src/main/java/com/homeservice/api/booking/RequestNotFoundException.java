package com.homeservice.api.booking;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The market has no request with this ID, or (for a customer) it is another customer's: both are
 * answered with 404, so a customer never learns that someone else's request exists.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such request.")
public class RequestNotFoundException extends RuntimeException {

	public RequestNotFoundException(UUID requestId) {
		super("No request " + requestId);
	}

}

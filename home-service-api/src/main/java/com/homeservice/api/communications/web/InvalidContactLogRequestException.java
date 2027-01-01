package com.homeservice.api.communications.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A request that does not match its schema: an unknown field or record type, a cursor this API did not
 * issue, or a missing or malformed Idempotency-Key. Answered with 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request does not match its schema.")
class InvalidContactLogRequestException extends RuntimeException {

	InvalidContactLogRequestException() {
		super("The request does not match its schema");
	}

}

package com.homeservice.api.fulfilment.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A request that does not match its schema (or a missing or malformed Idempotency-Key). Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request does not match its schema.")
class InvalidFulfilmentRequestException extends RuntimeException {

	InvalidFulfilmentRequestException() {
		super("The request does not match its schema");
	}

}

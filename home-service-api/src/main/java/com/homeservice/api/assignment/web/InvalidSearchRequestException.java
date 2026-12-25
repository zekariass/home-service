package com.homeservice.api.assignment.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A request body that does not match its schema in a way Bean Validation cannot say. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request does not match its schema.")
class InvalidSearchRequestException extends RuntimeException {

	InvalidSearchRequestException() {
		super("The request does not match its schema");
	}

}

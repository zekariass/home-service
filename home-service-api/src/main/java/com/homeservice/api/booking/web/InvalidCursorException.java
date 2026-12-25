package com.homeservice.api.booking.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A cursor this API did not issue. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The cursor is not valid.")
class InvalidCursorException extends RuntimeException {

	InvalidCursorException() {
		super("The cursor is not valid");
	}

}

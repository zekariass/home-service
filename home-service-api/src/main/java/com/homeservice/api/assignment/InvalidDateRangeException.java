package com.homeservice.api.assignment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A date range that ends before it starts or is longer than the operation allows. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The date range is not valid.")
public class InvalidDateRangeException extends RuntimeException {

	public InvalidDateRangeException(String message) {
		super(message);
	}

}

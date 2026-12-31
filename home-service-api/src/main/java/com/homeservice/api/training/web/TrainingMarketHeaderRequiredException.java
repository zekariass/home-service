package com.homeservice.api.training.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A staff training operation was called without the X-Market header. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The X-Market header is required.")
class TrainingMarketHeaderRequiredException extends RuntimeException {

	TrainingMarketHeaderRequiredException() {
		super("The X-Market header is required");
	}

}

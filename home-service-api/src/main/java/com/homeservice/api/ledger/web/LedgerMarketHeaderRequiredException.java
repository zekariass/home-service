package com.homeservice.api.ledger.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A staff ledger operation was called without the X-Market header. Answered with 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The X-Market header is required.")
class LedgerMarketHeaderRequiredException extends RuntimeException {

	LedgerMarketHeaderRequiredException() {
		super("The X-Market header is required");
	}

}

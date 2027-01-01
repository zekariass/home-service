package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No pay statement starts on this date for the provider: the date does not start a period, or
 * nothing was recorded for them in it (404).
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No pay statement starts on this date.")
public class PayStatementNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public PayStatementNotFoundException() {
		super("No pay statement for this period");
	}

}

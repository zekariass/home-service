package com.homeservice.api.billing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no payment attempt with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no payment attempt with this ID.")
public class PaymentAttemptNotFoundException extends RuntimeException {

	public PaymentAttemptNotFoundException(UUID attemptId) {
		super("No payment attempt " + attemptId + " in the current market");
	}

}

package com.homeservice.api.billing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no payment intent with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no payment intent with this ID.")
public class PaymentIntentNotFoundException extends RuntimeException {

	public PaymentIntentNotFoundException(UUID intentId) {
		super("No payment intent " + intentId + " in the current market");
	}

}

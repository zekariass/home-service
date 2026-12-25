package com.homeservice.api.billing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no payment link with this ID (staff operations). The API answers 404. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class PaymentLinkNotFoundByIdException extends RuntimeException {

	public PaymentLinkNotFoundByIdException(UUID linkId) {
		super("No payment link " + linkId + " in the current market");
	}

}

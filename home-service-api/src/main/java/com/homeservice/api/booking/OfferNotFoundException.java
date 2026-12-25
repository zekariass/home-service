package com.homeservice.api.booking;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The market has no offer with this ID, or (for a customer) it is not one they were sent: answered
 * with 404.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such offer.")
public class OfferNotFoundException extends RuntimeException {

	public OfferNotFoundException(UUID offerId) {
		super("No offer " + offerId);
	}

}

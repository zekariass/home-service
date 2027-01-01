package com.homeservice.api.fulfilment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 404: no rating the caller may see, in the current market: the customer has not rated the visit (or
 * it is not theirs), or staff named a rating the market does not have.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such rating.")
public class RatingNotFoundException extends RuntimeException {

	public RatingNotFoundException() {
		super("No such rating for the caller in the current market");
	}

}

package com.homeservice.api.pricing;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The input cannot be priced by the price book: it names a variant the book does not price, a
 * dimension has another kind than the book declares, the answers do not match their form version,
 * or the price would exceed the largest storable amount.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The request cannot be priced.")
public class InvalidPriceInputException extends RuntimeException {

	public InvalidPriceInputException(String message) {
		super(message);
	}

}

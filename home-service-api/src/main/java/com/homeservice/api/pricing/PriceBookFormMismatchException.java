package com.homeservice.api.pricing;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The price book in effect cannot price answers to the request's form version: it reads a
 * dimension that form version does not give (or gives with another kind, or from a sensitive
 * question), or tests a code it does not have. Pricing refuses rather than leave a charge,
 * surcharge or discount silently out of the price; a new price book version that fits the form
 * is needed.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The price book does not fit the request's form version.")
public class PriceBookFormMismatchException extends RuntimeException {

	private final List<String> problems;

	public PriceBookFormMismatchException(String message, List<String> problems) {
		super(message + ": " + problems);
		this.problems = List.copyOf(problems);
	}

	/** Every way the price book does not fit the form version. */
	public List<String> problems() {
		return problems;
	}

}

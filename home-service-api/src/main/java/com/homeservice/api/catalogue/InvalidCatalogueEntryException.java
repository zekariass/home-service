package com.homeservice.api.catalogue;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A catalogue change breaks a rule: a malformed or repeated code, missing English text, no
 * allowed model, an unknown category, risk tier, variant or coverage zone. Answered with 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The catalogue change is not valid.")
public class InvalidCatalogueEntryException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public InvalidCatalogueEntryException(String message) {
		super(message);
	}

}

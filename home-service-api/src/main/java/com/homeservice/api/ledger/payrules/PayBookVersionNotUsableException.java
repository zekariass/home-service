package com.homeservice.api.ledger.payrules;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A pay-book version that is not, and never was, in force cannot pay anyone: a draft, a version
 * awaiting approval, a rejected or discarded one, or a scheduled one cancelled (archived) before
 * it took effect. It tells a configuration problem (operations re-offer the work under the version
 * in force) apart from a caller's programming error.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The pay book version is not in force.")
public class PayBookVersionNotUsableException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public PayBookVersionNotUsableException(String message) {
		super(message);
	}

}

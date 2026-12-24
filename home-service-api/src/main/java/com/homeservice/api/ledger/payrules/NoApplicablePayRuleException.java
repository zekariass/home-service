package com.homeservice.api.ledger.payrules;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No rule of a required step of the evaluation matches the assignment: no base rule, or no
 * late-cancellation share for a late cancellation. The pay book does not cover the work, and
 * nothing assumes a rate; operations fix the pay book. The message names the pay book, the step
 * and the assignment's codes, never personal data.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The pay book has no rule for this work.")
public class NoApplicablePayRuleException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public NoApplicablePayRuleException(String message) {
		super(message);
	}

}

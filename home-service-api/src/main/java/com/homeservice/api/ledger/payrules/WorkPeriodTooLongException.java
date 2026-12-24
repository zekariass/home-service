package com.homeservice.api.ledger.payrules;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The period of one pay evaluation is longer than the configured plausibility limit
 * ({@code homeservice.pay-rules.max-work-period}): almost certainly a wrong start or end (a
 * check-out never recorded, a wrong year), not real work. Nothing is paid; the caller corrects the
 * facts.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The work period is implausibly long.")
public class WorkPeriodTooLongException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	public WorkPeriodTooLongException(String message) {
		super(message);
	}

}

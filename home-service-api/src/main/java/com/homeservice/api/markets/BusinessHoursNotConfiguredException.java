package com.homeservice.api.markets;

/**
 * The market's calendar has no business time to count: it has no business hours configured (for
 * example Uganda today), or every day for years ahead is closed. A configuration gap, not a caller
 * error.
 * <p>
 * OPEN-QUESTION (P0.13 PR, "business hours"): what an SLA timer does in a market without business
 * hours (refuse to start, or count calendar time) is not decided. Until it is, business-time
 * calculations there throw this, so the gap shows instead of a silent wrong deadline. Callers that
 * can carry on without a deadline catch it.
 */
public class BusinessHoursNotConfiguredException extends RuntimeException {

	public BusinessHoursNotConfiguredException(String message) {
		super(message);
	}

}

package com.homeservice.api.scheduling.policy;

import java.util.List;

/**
 * A stored policy version cannot be evaluated: its content does not match its kind's format
 * (every draft is validated, so this means a schema version this code does not read), or a value
 * does not fit the currency it is evaluated in (for example a fixed fee of ETB 10.005, or a
 * rounding step finer than the currency's minor unit). A configuration error, not a client error.
 */
public class InvalidPolicyException extends RuntimeException {

	private final List<String> problems;

	public InvalidPolicyException(String policy, List<String> problems) {
		super("Policy " + policy + " cannot be evaluated: " + String.join("; ", problems));
		this.problems = List.copyOf(problems);
	}

	/** What is wrong, in words an Admin user can act on. */
	public List<String> problems() {
		return this.problems;
	}

}

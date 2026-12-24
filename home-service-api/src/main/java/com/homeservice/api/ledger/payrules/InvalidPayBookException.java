package com.homeservice.api.ledger.payrules;

import java.util.List;

/**
 * A stored pay-book version cannot be evaluated: its content breaks the format (for example a
 * version written with another schema version), or its amounts do not fit its currency. Content
 * is validated before a draft is saved, so this means a format change or a currency change since.
 */
public class InvalidPayBookException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final List<String> problems;

	public InvalidPayBookException(String payBook, List<String> problems) {
		super("Pay book " + payBook + " cannot be evaluated: " + String.join("; ", problems));
		this.problems = List.copyOf(problems);
	}

	/** The problems found, in words an Admin user can act on. */
	public List<String> problems() {
		return this.problems;
	}

}

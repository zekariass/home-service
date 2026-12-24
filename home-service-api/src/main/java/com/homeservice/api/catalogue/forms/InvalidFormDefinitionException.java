package com.homeservice.api.catalogue.forms;

import java.util.List;

/** Thrown when a form definition breaks the format's rules. */
public class InvalidFormDefinitionException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final List<String> problems;

	public InvalidFormDefinitionException(List<String> problems) {
		super("Invalid form definition: " + String.join("; ", problems));
		this.problems = List.copyOf(problems);
	}

	/**
	 * Every problem found, each starting with the path of the offending part, for example
	 * {@code questions[2].showIf.question: must refer to an earlier question}.
	 */
	public List<String> problems() {
		return problems;
	}

}

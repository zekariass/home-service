package com.homeservice.api.administration.versioning;

import java.util.List;

/**
 * Thrown when configuration content is not a JSON object or fails its type's validator.
 */
public class InvalidConfigContentException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final List<String> problems;

	public InvalidConfigContentException(List<String> problems) {
		super("Invalid configuration content: " + String.join("; ", problems));
		this.problems = List.copyOf(problems);
	}

	/** Every problem found. */
	public List<String> problems() {
		return this.problems;
	}

}

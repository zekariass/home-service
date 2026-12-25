package com.homeservice.api.booking;

import java.util.Objects;

import tools.jackson.databind.node.ObjectNode;

/**
 * Answers given to one published form version.
 *
 * @param formVersion the form version number the client rendered
 * @param answers the answers by question ID
 */
public record AnswersInput(int formVersion, ObjectNode answers) {

	public AnswersInput {
		answers = Objects.requireNonNull(answers, "answers").deepCopy();
	}

	@Override
	public ObjectNode answers() {
		return this.answers.deepCopy();
	}

	/** Without the answers, which can be personal data. */
	@Override
	public String toString() {
		return "AnswersInput[formVersion=" + this.formVersion + "]";
	}

}

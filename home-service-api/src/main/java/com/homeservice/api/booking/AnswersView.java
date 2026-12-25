package com.homeservice.api.booking;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import tools.jackson.databind.node.ObjectNode;

/**
 * Answers kept with the form version they were given to (Design §5.6). They can be personal data:
 * never logged; {@link #toString} leaves them out.
 *
 * @param formVersion the form version's number
 * @param formVersionId its ID
 * @param answers the answers by question ID, without the withheld ones
 * @param withheldQuestions for staff without {@code booking.view-safeguarding-details}: every
 * {@code child_or_elderly} question of the form version, answered or not, whose answers are left out
 * of {@code answers}; empty otherwise
 */
public record AnswersView(int formVersion, UUID formVersionId, ObjectNode answers, List<String> withheldQuestions) {

	public AnswersView {
		Objects.requireNonNull(formVersionId, "formVersionId");
		answers = answers.deepCopy();
		withheldQuestions = List.copyOf(withheldQuestions);
	}

	@Override
	public ObjectNode answers() {
		return this.answers.deepCopy();
	}

	@Override
	public String toString() {
		return "AnswersView[formVersion=" + this.formVersion + ", withheld=" + this.withheldQuestions.size() + "]";
	}

}

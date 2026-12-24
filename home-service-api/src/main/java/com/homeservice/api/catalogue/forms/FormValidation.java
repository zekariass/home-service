package com.homeservice.api.catalogue.forms;

import java.util.List;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The result of validating answers against a form.
 *
 * @param errors every error, in the order of {@link FormValidator}; empty when the answers are
 * valid
 * @param normalized the answers as they are stored, when valid: the non-empty answers of shown
 * questions, in question order, multiple choices in option order and numbers as integers
 * @param dimensions the pricing dimensions the answers give, when valid
 */
public record FormValidation(List<AnswerError> errors, @Nullable ObjectNode normalized,
		@Nullable PricingDimensions dimensions) {

	public FormValidation {
		errors = List.copyOf(errors);
		if (errors.isEmpty() != (normalized != null) || errors.isEmpty() != (dimensions != null)) {
			throw new IllegalArgumentException("Valid answers have normalized answers and dimensions, invalid ones not");
		}
		normalized = (normalized != null) ? normalized.deepCopy() : null;
	}

	public boolean valid() {
		return errors.isEmpty();
	}

	/** The errors or the dimension keys, never the answers, which can be personal data. */
	@Override
	public String toString() {
		return (dimensions != null) ? "FormValidation[valid, dimensions " + dimensions.values().keySet() + "]"
				: "FormValidation[invalid, " + AnswerError.describe(errors) + "]";
	}

	/** A copy of the normalized answers, when valid. */
	@Override
	public @Nullable ObjectNode normalized() {
		return (normalized != null) ? normalized.deepCopy() : null;
	}

	/**
	 * The normalized answers and dimensions.
	 * @throws InvalidFormAnswersException if the answers are invalid
	 */
	public Valid orThrow() {
		if (!valid()) {
			throw new InvalidFormAnswersException(errors);
		}
		return new Valid(normalized(), dimensions);
	}

	/** Valid answers: what is stored, and what pricing reads. */
	public record Valid(JsonNode answers, PricingDimensions dimensions) {

		public Valid {
			answers = answers.deepCopy();
		}

		@Override
		public JsonNode answers() {
			return answers.deepCopy();
		}

		/** The dimension keys, never the answers, which can be personal data. */
		@Override
		public String toString() {
			return "Valid[dimensions " + dimensions.values().keySet() + "]";
		}

	}

}

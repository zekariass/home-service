package com.homeservice.api.catalogue.forms;

import java.util.List;
import java.util.Objects;

/**
 * A show-if condition on an earlier question's answer.
 *
 * @param question the id of the earlier question
 * @param operator how the answer is compared
 * @param values the value ({@link Operator#EQUALS}, {@link Operator#INCLUDES}) or values
 * ({@link Operator#IN}): option codes as {@code String}, booleans as {@code Boolean}, integers as
 * {@code Long}
 */
public record Condition(String question, Operator operator, List<Object> values) {

	public Condition {
		Objects.requireNonNull(question, "question");
		Objects.requireNonNull(operator, "operator");
		values = List.copyOf(values);
	}

	/** How a condition compares the answer. */
	public enum Operator {

		/** The answer equals the value: an option code, a boolean or an integer. */
		EQUALS("equals"),

		/** The answer is one of the values: option codes or integers. */
		IN("in"),

		/** A multiple-choice answer contains the option code. */
		INCLUDES("includes");

		private final String code;

		Operator(String code) {
			this.code = code;
		}

		/** The operator as written in a definition. */
		public String code() {
			return code;
		}

	}

}

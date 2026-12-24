package com.homeservice.api.catalogue.forms;

import java.util.Objects;

/**
 * One option of a choice question.
 *
 * @param code the answer value, unique within the question
 * @param dimensionValue the value the option gives the question's pricing dimension: the
 * definition's {@code dimensionValue}, or the code when it has none
 */
public record Option(String code, String dimensionValue) {

	public Option {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(dimensionValue, "dimensionValue");
	}

}

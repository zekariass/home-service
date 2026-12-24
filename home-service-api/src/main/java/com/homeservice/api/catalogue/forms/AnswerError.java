package com.homeservice.api.catalogue.forms;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * One rejected answer.
 *
 * @param question the question id (or, for {@link AnswerErrorCode#UNKNOWN_QUESTION}, the unknown
 * key), or {@code null} for an error about the answers as a whole
 * @param code why
 */
public record AnswerError(@Nullable String question, AnswerErrorCode code) {

	public AnswerError {
		Objects.requireNonNull(code, "code");
	}

	@Override
	public String toString() {
		return (question != null ? question : "(answers)") + ": " + code.code();
	}

}

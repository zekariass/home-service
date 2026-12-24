package com.homeservice.api.catalogue.forms;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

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

	/** At most this many errors are described in a message. */
	static final int DESCRIBED_ERRORS = 20;

	/**
	 * The question id and code, or for {@link AnswerErrorCode#UNKNOWN_QUESTION} only the code:
	 * an unknown key is client input, of any length, and may hold personal data.
	 */
	@Override
	public String toString() {
		if (code == AnswerErrorCode.UNKNOWN_QUESTION) {
			return "(unknown key): " + code.code();
		}
		return (question != null ? question : "(answers)") + ": " + code.code();
	}

	/**
	 * A bounded description of errors for messages and logs: at most {@value #DESCRIBED_ERRORS},
	 * then a count, and never an answer or an unknown key.
	 */
	static String describe(List<AnswerError> errors) {
		String described = errors.stream().limit(DESCRIBED_ERRORS).map(AnswerError::toString)
			.collect(Collectors.joining(", ", "[", errors.size() > DESCRIBED_ERRORS ? ", ...]" : "]"));
		return errors.size() + (errors.size() == 1 ? " error " : " errors ") + described;
	}

}

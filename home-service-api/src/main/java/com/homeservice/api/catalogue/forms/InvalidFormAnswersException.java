package com.homeservice.api.catalogue.forms;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when answers do not satisfy their form. The errors name question ids and error codes
 * only, never the answers themselves, which can be personal data.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The answers do not satisfy the service's form.")
public class InvalidFormAnswersException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final List<AnswerError> errors;

	public InvalidFormAnswersException(List<AnswerError> errors) {
		super("Invalid form answers: " + AnswerError.describe(errors));
		this.errors = List.copyOf(errors);
	}

	public List<AnswerError> errors() {
		return errors;
	}

}

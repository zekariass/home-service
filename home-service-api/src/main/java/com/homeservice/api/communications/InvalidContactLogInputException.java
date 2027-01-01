package com.homeservice.api.communications;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 422: well-formed input that cannot be accepted, with every problem found (booking's
 * InvalidInputProblem with {@code errors}, communications.yaml ContactLogInvalidInput). The message
 * names pointers and codes only, never a value.
 */
public class InvalidContactLogInputException extends ErrorResponseException {

	private final List<InputError> errors;

	public InvalidContactLogInputException(List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("An invalid input has at least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public InvalidContactLogInputException(String pointer, String code) {
		this(List.of(new InputError(pointer, code)));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	@Override
	public String getMessage() {
		return "Invalid input: "
				+ this.errors.stream().map(error -> error.pointer() + " " + error.code()).collect(Collectors.joining(", "));
	}

	/**
	 * One problem: where, as a JSON pointer into the request body, and a stable code.
	 * @param pointer for example {@code /followUp/dueAt}
	 * @param code for example {@code due_in_past}
	 */
	public record InputError(String pointer, String code) {

	}

	private static ProblemDetail problem(List<InputError> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The input is not acceptable.");
		problem.setTitle("Unprocessable Content");
		problem.setType(URI.create("about:blank"));
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

}

package com.homeservice.api.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed input that cannot be accepted against the records, with every problem found
 * (support.yaml SafeguardingInvalidInput: booking's InvalidInputProblem with {@code errors}; support
 * declares its own exception because it never depends on booking). The message
 * names pointers and codes only, never a value.
 */
public class InvalidSafeguardingInputException extends ErrorResponseException {

	private final List<InputError> errors;

	public InvalidSafeguardingInputException(String detail, List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(detail, errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("An invalid input has at least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public InvalidSafeguardingInputException(String detail, String pointer, String code) {
		this(detail, List.of(new InputError(pointer, code)));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	@Override
	public String getMessage() {
		return "Invalid input: " + this.errors.stream().map(error -> error.pointer() + " " + error.code())
			.collect(Collectors.joining(", "));
	}

	/**
	 * One problem: where, as a JSON pointer into the request body, and a stable code.
	 * @param pointer for example {@code /providerId}
	 * @param code for example {@code provider_not_cleared}
	 */
	public record InputError(String pointer, String code) {

	}

	private static ProblemDetail problem(String detail, List<InputError> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, detail);
		problem.setTitle("Unprocessable Content");
		problem.setType(URI.create("about:blank"));
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

}

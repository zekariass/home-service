package com.homeservice.api.provider;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed, but not acceptable in the record's or the market's state (422, booking's
 * InvalidInputProblem): {@code errors} lists each problem with a JSON pointer into the request and
 * a stable code. Never a value from the request.
 */
public class ProviderInvalidInputException extends ErrorResponseException {

	private final List<InputError> errors;

	public ProviderInvalidInputException(List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("At least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public ProviderInvalidInputException(String pointer, String code) {
		this(List.of(new InputError(pointer, code)));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	@Override
	public String getMessage() {
		return "Invalid provider input: "
				+ this.errors.stream().map(error -> error.pointer() + " " + error.code()).collect(Collectors.joining(", "));
	}

	private static ProblemDetail problem(List<InputError> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The request cannot be applied to the record in its current state.");
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

	/** One problem: where in the request (a JSON pointer) and a stable code, such as {@code unknown_zone}. */
	public record InputError(String pointer, String code) {

		public InputError {
			Objects.requireNonNull(pointer, "pointer");
			Objects.requireNonNull(code, "code");
		}

	}

}

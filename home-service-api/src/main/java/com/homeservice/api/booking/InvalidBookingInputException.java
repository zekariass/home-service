package com.homeservice.api.booking;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed input that cannot be accepted, with every problem found (contract InvalidInput):
 * for example answers that fail their form version's validation, an address outside every coverage
 * zone, or a service that is not active. Answered with 422 and the {@code errors} list. The message
 * names pointers and codes only, never a value.
 */
public class InvalidBookingInputException extends ErrorResponseException {

	private final List<InputError> errors;

	public InvalidBookingInputException(String detail, List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(detail, errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("An invalid input has at least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public InvalidBookingInputException(String detail, InputError error) {
		this(detail, List.of(error));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	@Override
	public String getMessage() {
		return "Invalid input: " + this.errors.stream().map(error -> error.pointer() + " " + error.code())
			.collect(Collectors.joining(", "));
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

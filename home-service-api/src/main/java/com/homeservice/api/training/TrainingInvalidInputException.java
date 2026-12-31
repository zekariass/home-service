package com.homeservice.api.training;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed, but not acceptable against stored data (422, booking's InvalidInputProblem):
 * {@code errors} lists each problem with a JSON pointer into the request (or into the draft, for a
 * publication) and a stable code. Never a value from the request, and never anything that depends
 * on a quiz's answer key (training.yaml "QUIZZES").
 */
public class TrainingInvalidInputException extends ErrorResponseException {

	private final List<InputError> errors;

	public TrainingInvalidInputException(String detail, List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(detail, errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("At least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public TrainingInvalidInputException(String pointer, String code) {
		this("The request is not acceptable.", List.of(new InputError(pointer, code)));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	/** Throws the errors, if there are any. */
	static void throwIfAny(String detail, List<InputError> errors) {
		if (!errors.isEmpty()) {
			throw new TrainingInvalidInputException(detail, errors);
		}
	}

	@Override
	public String getMessage() {
		return "Invalid training input: "
				+ this.errors.stream().map(error -> error.pointer() + " " + error.code()).collect(Collectors.joining(", "));
	}

	private static ProblemDetail problem(String detail, List<InputError> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, detail);
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

	/** One problem: where (a JSON pointer) and a stable code, such as {@code unknown_language}. */
	public record InputError(String pointer, String code) {

		public InputError {
			Objects.requireNonNull(pointer, "pointer");
			Objects.requireNonNull(code, "code");
		}

	}

}

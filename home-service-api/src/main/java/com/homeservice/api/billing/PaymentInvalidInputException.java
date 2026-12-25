package com.homeservice.api.billing;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A well-formed checkout request that is not acceptable (422, booking's InvalidInputProblem):
 * {@code errors} lists each problem with a JSON pointer into the request and a stable code
 * ({@code method_not_available}, {@code phone_number_required}, {@code phone_number_invalid},
 * {@code phone_number_limit_reached}). Never a value from the request.
 */
public class PaymentInvalidInputException extends ErrorResponseException {

	public static final String METHOD_NOT_AVAILABLE = "method_not_available";

	public static final String PHONE_NUMBER_REQUIRED = "phone_number_required";

	public static final String PHONE_NUMBER_INVALID = "phone_number_invalid";

	public static final String PHONE_NUMBER_LIMIT_REACHED = "phone_number_limit_reached";

	private final InputError error;

	public PaymentInvalidInputException(String pointer, String code) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(new InputError(pointer, code)), null);
		this.error = new InputError(pointer, code);
	}

	public InputError error() {
		return this.error;
	}

	@Override
	public String getMessage() {
		return "Invalid payment input: " + this.error.pointer() + " " + this.error.code();
	}

	private static ProblemDetail problem(InputError error) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The input is not acceptable.");
		problem.setProperty("errors", List.of(Map.of("pointer", error.pointer(), "code", error.code())));
		return problem;
	}

	/** One problem: where in the request (a JSON pointer) and a stable code. */
	public record InputError(String pointer, String code) {

		public InputError {
			Objects.requireNonNull(pointer, "pointer");
			Objects.requireNonNull(code, "code");
		}

	}

}

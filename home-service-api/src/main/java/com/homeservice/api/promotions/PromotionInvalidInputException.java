package com.homeservice.api.promotions;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed, but not acceptable (422, booking's InvalidInputProblem): {@code errors} lists each
 * problem with a JSON pointer into the request and a stable code, for example
 * {@code usage_limit_reached} at {@code /code}. Never a value from the request.
 */
public class PromotionInvalidInputException extends ErrorResponseException {

	// Codes of applyMyPromotionCode (promotions.yaml), at /code.
	public static final String CODE_NOT_FOUND = "code_not_found";

	public static final String FIRST_BOOKING_ONLY = "first_booking_only";

	public static final String SERVICE_NOT_ELIGIBLE = "service_not_eligible";

	public static final String MINIMUM_SPEND_NOT_MET = "minimum_spend_not_met";

	public static final String NOTHING_TO_DISCOUNT = "nothing_to_discount";

	public static final String USAGE_LIMIT_REACHED = "usage_limit_reached";

	public static final String CUSTOMER_LIMIT_REACHED = "customer_limit_reached";

	public static final String CODE_LIMIT_PER_INVOICE = "code_limit_per_invoice";

	// Codes of applyMyServiceCredit, at / (NOTHING_TO_DISCOUNT too); INVALID at /maximumAmount.
	public static final String NO_CREDIT_AVAILABLE = "no_credit_available";

	public static final String CREDIT_NOT_WITH_CODE = "credit_not_with_code";

	// Codes of the staff operations.
	public static final String REQUIRED = "required";

	public static final String INVALID = "invalid";

	public static final String NOT_ALLOWED = "not_allowed";

	public static final String CURRENCY_MISMATCH = "currency_mismatch";

	public static final String VALIDITY_ORDER = "validity_order";

	public static final String VALIDITY_PASSED = "validity_passed";

	public static final String UNKNOWN_SERVICE = "unknown_service";

	public static final String CODE_TAKEN = "code_taken";

	public static final String INCOMPLETE = "incomplete";

	private final List<InputError> errors;

	public PromotionInvalidInputException(String detail, List<InputError> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(detail, errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("At least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public PromotionInvalidInputException(String pointer, String code) {
		this("The request is not acceptable.", List.of(new InputError(pointer, code)));
	}

	/** A refusal of applyMyPromotionCode: one error at {@code /code}. */
	public static PromotionInvalidInputException code(String code) {
		return new PromotionInvalidInputException("This code cannot be used on this invoice.",
				List.of(new InputError("/code", code)));
	}

	/** A refusal of applyMyServiceCredit: one error at {@code /}. */
	public static PromotionInvalidInputException credit(String code) {
		return new PromotionInvalidInputException("Service credit cannot be used on this invoice.",
				List.of(new InputError("/", code)));
	}

	public List<InputError> errors() {
		return this.errors;
	}

	/** Throws the errors, if there are any. */
	static void throwIfAny(List<InputError> errors) {
		if (!errors.isEmpty()) {
			throw new PromotionInvalidInputException("The request is not acceptable.", errors);
		}
	}

	@Override
	public String getMessage() {
		return "Invalid promotions input: "
				+ this.errors.stream().map(error -> error.pointer() + " " + error.code()).collect(Collectors.joining(", "));
	}

	private static ProblemDetail problem(String detail, List<InputError> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, detail);
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

	/** One problem: where (a JSON pointer) and a stable code. */
	public record InputError(String pointer, String code) {

		public InputError {
			Objects.requireNonNull(pointer, "pointer");
			Objects.requireNonNull(code, "code");
		}

	}

}

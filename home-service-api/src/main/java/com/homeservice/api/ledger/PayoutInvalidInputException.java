package com.homeservice.api.ledger;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed, but not acceptable (422, booking's InvalidInputProblem; ledger.yaml
 * PayoutInvalidInput): one or more errors, each a JSON pointer and a stable code. Never a value from
 * the request (an account number, a name or a line of a bank file).
 */
public class PayoutInvalidInputException extends ErrorResponseException {

	public static final String UNKNOWN_CHANNEL = "unknown_channel";

	public static final String INSTITUTION_REQUIRED = "institution_required";

	public static final String UNKNOWN_INSTITUTION = "unknown_institution";

	public static final String INVALID = "invalid";

	public static final String REQUIRED = "required";

	public static final String IN_FUTURE = "in_future";

	public static final String NOTHING_TO_PAY = "nothing_to_pay";

	public static final String NOTE_REQUIRED = "note_required";

	public static final String UNREADABLE_FILE = "unreadable_file";

	public static final String UNKNOWN_ITEM = "unknown_item";

	public static final String DUPLICATE_ITEM = "duplicate_item";

	public static final String ITEM_NOT_SENT = "item_not_sent";

	public static final String OUTCOME_CONFLICT = "outcome_conflict";

	public static final String UNKNOWN_FAILURE_CODE = "unknown_failure_code";

	private static final long serialVersionUID = 1L;

	/** One problem: where, and its code. */
	public record Error(String pointer, String code) {

		public Error {
			Objects.requireNonNull(pointer, "pointer");
			Objects.requireNonNull(code, "code");
		}

	}

	private final transient List<Error> errors;

	public PayoutInvalidInputException(String pointer, String code) {
		this(List.of(new Error(pointer, code)));
	}

	public PayoutInvalidInputException(List<Error> errors) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(errors), null);
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("An invalid input needs at least one error");
		}
		this.errors = List.copyOf(errors);
	}

	public List<Error> errors() {
		return this.errors;
	}

	@Override
	public String getMessage() {
		return "Invalid payout input: " + this.errors;
	}

	private static ProblemDetail problem(List<Error> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The request is not acceptable.");
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return problem;
	}

}

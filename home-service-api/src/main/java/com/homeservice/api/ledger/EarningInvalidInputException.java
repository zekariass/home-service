package com.homeservice.api.ledger;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Well-formed, but not acceptable (422, booking's InvalidInputProblem; ledger.yaml
 * LedgerInvalidInput): one error with a JSON pointer and a stable code, for example
 * {@code reason_required} at {@code /reason}. Never a value from the request.
 */
public class EarningInvalidInputException extends ErrorResponseException {

	public static final String REASON_REQUIRED = "reason_required";

	public static final String NOTE_REQUIRED = "note_required";

	private static final long serialVersionUID = 1L;

	private final String pointer;

	private final String code;

	public EarningInvalidInputException(String pointer, String code) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(pointer, code), null);
		this.pointer = pointer;
		this.code = code;
	}

	public String pointer() {
		return this.pointer;
	}

	public String code() {
		return this.code;
	}

	@Override
	public String getMessage() {
		return "Invalid earning input: " + this.pointer + " " + this.code;
	}

	private static ProblemDetail problem(String pointer, String code) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The request is not acceptable.");
		problem.setProperty("errors", List.of(Map.of("pointer", pointer, "code", code)));
		return problem;
	}

}

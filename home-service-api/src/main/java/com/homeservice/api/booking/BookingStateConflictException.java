package com.homeservice.api.booking;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The record's current state does not allow the action, for example accepting a superseded version
 * or a customer changing a submitted request: answered with 409, problem type {@value #TYPE}.
 * Retrying does not help; the client reloads to see the state. The message names IDs, statuses and
 * the action only.
 */
public class BookingStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:booking-state-conflict";

	private final String reason;

	/**
	 * @param detail the developer-facing detail of the problem
	 * @param reason what refused it, for logs and tests (a status, a guard name); never personal data
	 */
	public BookingStateConflictException(String detail, String reason) {
		super(HttpStatus.CONFLICT, problem(detail), null);
		this.reason = reason;
	}

	/** What refused the action, for example {@code status DRAFT} or {@code guard before-expiry}. */
	public String reason() {
		return this.reason;
	}

	@Override
	public String getMessage() {
		return "Not allowed in the current state: " + this.reason;
	}

	private static ProblemDetail problem(String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not allowed in the current state");
		return problem;
	}

}

package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 409, problem type {@value #TYPE}: the visit's or the occurrence's state does not allow this;
 * retrying does not help. The message names IDs, statuses and the action only.
 */
public class FulfilmentStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:fulfilment-state-conflict";

	private final String reason;

	/** @param reason what refused it, for logs and tests (a status, a guard name); never personal data */
	public FulfilmentStateConflictException(String reason) {
		super(HttpStatus.CONFLICT, problem(), null);
		this.reason = reason;
	}

	public String reason() {
		return this.reason;
	}

	@Override
	public String getMessage() {
		return "Fulfilment state conflict: " + this.reason;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The visit or its occurrence is not in a state that allows this.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not allowed in the current state");
		return problem;
	}

}

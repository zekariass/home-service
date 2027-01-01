package com.homeservice.api.communications;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: another request with the same Idempotency-Key is being handled at the same time. */
public class ContactLogIdempotencyInProgressException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-request-in-progress";

	public ContactLogIdempotencyInProgressException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "A request with this Idempotency-Key is still being handled. Retry shortly.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Request in progress");
		return problem;
	}

}

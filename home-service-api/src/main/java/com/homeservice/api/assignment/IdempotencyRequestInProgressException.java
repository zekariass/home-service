package com.homeservice.api.assignment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the first request with the same Idempotency-Key is still being handled (OFFLINE AND RETRIES). */
public class IdempotencyRequestInProgressException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-request-in-progress";

	public IdempotencyRequestInProgressException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The first request with this Idempotency-Key is still being handled.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Request in progress");
		return problem;
	}

}

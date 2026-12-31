package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the first request with the same Idempotency-Key is still being handled (OFFLINE AND RETRIES). */
public class FulfilmentIdempotencyInProgressException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-request-in-progress";

	public FulfilmentIdempotencyInProgressException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The first request with this Idempotency-Key is still being handled.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Request in progress");
		return problem;
	}

}

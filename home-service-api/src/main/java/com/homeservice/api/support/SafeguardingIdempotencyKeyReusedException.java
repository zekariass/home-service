package com.homeservice.api.support;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 422: the Idempotency-Key was used before with another path or body (OFFLINE AND RETRIES). */
public class SafeguardingIdempotencyKeyReusedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-key-reused";

	public SafeguardingIdempotencyKeyReusedException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "This Idempotency-Key was used for another request.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Idempotency key reused");
		return problem;
	}

}

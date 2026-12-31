package com.homeservice.api.training;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The Idempotency-Key was used by the same caller for this operation with another path or body
 * (422 {@code urn:home-service:problem:idempotency-key-reused}, fulfilment.yaml).
 */
public class TrainingIdempotencyKeyReusedException extends ErrorResponseException {

	public TrainingIdempotencyKeyReusedException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	@Override
	public String getMessage() {
		return "Idempotency-Key reused for another request";
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"This Idempotency-Key was used for a different request.");
		problem.setType(URI.create("urn:home-service:problem:idempotency-key-reused"));
		problem.setTitle("Idempotency key reused");
		return problem;
	}

}

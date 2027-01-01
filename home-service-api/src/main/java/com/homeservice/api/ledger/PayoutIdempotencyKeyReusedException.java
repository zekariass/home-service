package com.homeservice.api.ledger;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The Idempotency-Key was used by the same caller for the same operation with another request (422
 * {@code urn:home-service:problem:idempotency-key-reused}, fulfilment's problem, without
 * {@code errors}).
 */
public class PayoutIdempotencyKeyReusedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-key-reused";

	private static final long serialVersionUID = 1L;

	public PayoutIdempotencyKeyReusedException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	@Override
	public String getMessage() {
		return "Idempotency-Key reused with another request";
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"This Idempotency-Key was used for a different request.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Idempotency key reused");
		return problem;
	}

}

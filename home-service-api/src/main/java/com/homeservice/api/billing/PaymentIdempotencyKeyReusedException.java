package com.homeservice.api.billing;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The Idempotency-Key was used by the same caller for another request body or invoice (422
 * {@code urn:home-service:problem:idempotency-key-reused}).
 */
public class PaymentIdempotencyKeyReusedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-key-reused";

	public PaymentIdempotencyKeyReusedException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	@Override
	public String getMessage() {
		return "Idempotency-Key reused for another request";
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"This Idempotency-Key was used for a different request.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Idempotency key reused");
		return problem;
	}

}

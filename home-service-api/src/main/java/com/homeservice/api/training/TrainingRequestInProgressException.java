package com.homeservice.api.training;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A request with the same Idempotency-Key was being handled at the same time (409
 * {@code urn:home-service:problem:idempotency-request-in-progress}): retry shortly.
 */
public class TrainingRequestInProgressException extends ErrorResponseException {

	public TrainingRequestInProgressException(Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
	}

	@Override
	public String getMessage() {
		return "A request with this Idempotency-Key is still being handled";
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"A request with this Idempotency-Key is still being handled. Retry shortly.");
		problem.setType(URI.create("urn:home-service:problem:idempotency-request-in-progress"));
		problem.setTitle("Request in progress");
		return problem;
	}

}

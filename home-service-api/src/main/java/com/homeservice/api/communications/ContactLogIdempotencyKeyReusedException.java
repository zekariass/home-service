package com.homeservice.api.communications;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 422: the caller used the Idempotency-Key before for this operation with another body. */
public class ContactLogIdempotencyKeyReusedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:idempotency-key-reused";

	public ContactLogIdempotencyKeyReusedException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "This Idempotency-Key was used for a different request.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Idempotency key reused");
		return problem;
	}

}

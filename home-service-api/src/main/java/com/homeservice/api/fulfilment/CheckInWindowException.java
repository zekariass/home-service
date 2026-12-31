package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: outside the check-in, en-route or mark-missed window (fulfilment.yaml). Not kept as an Idempotency-Key outcome: an early tap retried later can still succeed. */
public class CheckInWindowException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:check-in-window";

	public CheckInWindowException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The action is outside its window: the check-in, en-route or mark-missed window.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Outside the window");
		return problem;
	}

}

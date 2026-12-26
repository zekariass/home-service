package com.homeservice.api.assignment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: a RUNNING or PAUSED automatic run covers the slot, or the request changes the slots (P1.C3-C Q9, Q13). */
public class AutomaticRunActiveException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:automatic-run-active";

	public AutomaticRunActiveException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "An automatic run is working on this occurrence. Take it over first.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Automatic assignment is running");
		return problem;
	}

}

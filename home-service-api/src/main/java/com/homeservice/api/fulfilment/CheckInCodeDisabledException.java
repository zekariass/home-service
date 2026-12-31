package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: code and QR check-in are disabled for the visit, after its total cap of wrong attempts (CHECK-IN CODE). */
public class CheckInCodeDisabledException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:check-in-code-disabled";

	public CheckInCodeDisabledException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Code and QR check-in are off for this visit. Check in by GPS or through operations.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Code check-in disabled");
		return problem;
	}

}

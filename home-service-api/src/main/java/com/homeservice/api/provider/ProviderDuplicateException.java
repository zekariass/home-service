package com.homeservice.api.provider;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Another open provider record of the market has this phone number (409
 * {@code urn:home-service:problem:provider-duplicate}, Q2). Neither the number nor the other
 * record is named.
 */
public class ProviderDuplicateException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:provider-duplicate";

	public ProviderDuplicateException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"Another open provider record of this market has this phone number.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Duplicate provider");
		return problem;
	}

}

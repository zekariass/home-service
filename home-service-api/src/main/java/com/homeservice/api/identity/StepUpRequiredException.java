package com.homeservice.api.identity;

import java.net.URI;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A sensitive action needs a fresh verification of the signed-in user (Design §15.10, §16).
 * Answered with 401, problem type {@value #TYPE}, and, following RFC 9470, a
 * {@code WWW-Authenticate: Bearer error="insufficient_user_authentication"} header with the
 * accepted {@code max_age}. The client runs the step-up flow and retries.
 */
public class StepUpRequiredException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:step-up-required";

	public StepUpRequiredException(Duration maxAge) {
		super(HttpStatus.UNAUTHORIZED, problem(), null);
		getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
				"Bearer error=\"insufficient_user_authentication\", error_description=\"A fresh verification is required\", max_age="
						+ maxAge.toSeconds());
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
				"This action needs a fresh verification of the signed-in user.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Step-up verification required");
		return problem;
	}

}

package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 422: the code or QR value is wrong. The same answer whatever was wrong, without the attempts left (CHECK-IN CODE). */
public class CheckInCodeInvalidException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:check-in-code-invalid";

	public CheckInCodeInvalidException() {
		super(HttpStatus.UNPROCESSABLE_CONTENT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "The check-in code was not accepted.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Check-in code not accepted");
		return problem;
	}

}

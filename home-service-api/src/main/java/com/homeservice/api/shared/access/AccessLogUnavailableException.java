package com.homeservice.api.shared.access;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 503, {@value #TYPE} (support.yaml AccessLogUnavailable): the response would show sensitive
 * household details, and the access could not be recorded, so nothing is shown (fail closed).
 */
public class AccessLogUnavailableException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:access-log-unavailable";

	public AccessLogUnavailableException(@Nullable Throwable cause) {
		super(HttpStatus.SERVICE_UNAVAILABLE, problem(), cause);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"The access could not be recorded, so the details are not shown. Retry later.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Access log unavailable");
		return problem;
	}

}

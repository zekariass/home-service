package com.homeservice.api.assignment;

import java.net.URI;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Too many candidate searches are running in this instance at once, and this one did not get a turn
 * within {@code home-service.assignment.search-admission-wait} (assignment.yaml
 * CandidateSearchBusy). Answered with 503 and a {@code Retry-After} header in whole seconds. Nothing
 * was searched, recorded or counted against the rate limit.
 */
public class CandidateSearchBusyException extends ErrorResponseException {

	static final URI TYPE = URI.create("urn:home-service:problem:candidate-search-busy");

	public CandidateSearchBusyException(Duration retryAfter) {
		super(HttpStatus.SERVICE_UNAVAILABLE, problem(), null);
		long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"Too many candidate searches are running. Try again shortly.");
		problem.setType(TYPE);
		return problem;
	}

}

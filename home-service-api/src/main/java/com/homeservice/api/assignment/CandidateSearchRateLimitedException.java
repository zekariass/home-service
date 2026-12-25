package com.homeservice.api.assignment;

import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The staff user ran more than {@code candidateSearchesPerStaffPerHour} candidate searches in the
 * last hour (assignment.yaml CANDIDATE SEARCH, Q12). Answered with 429 and a {@code Retry-After}
 * header in whole seconds.
 */
public class CandidateSearchRateLimitedException extends ErrorResponseException {

	private final Duration retryAfter;

	public CandidateSearchRateLimitedException(Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS, ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
				"Too many candidate searches. Try again later."), null);
		this.retryAfter = retryAfter;
		long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
	}

	public Duration retryAfter() {
		return this.retryAfter;
	}

}

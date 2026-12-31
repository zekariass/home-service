package com.homeservice.api.fulfilment;

import java.net.URI;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 429, problem type {@value #TYPE}, with {@code Retry-After} in whole seconds: too many wrong codes on
 * this visit, or by this provider; code and QR check-in are refused, even with the right code, until
 * then (CHECK-IN CODE). GPS check-in is still possible. Never kept as an Idempotency-Key outcome.
 */
public class CheckInCodeLockedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:check-in-code-locked";

	private final Duration retryAfter;

	public CheckInCodeLockedException(Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS, problem(), null);
		this.retryAfter = retryAfter;
		long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
	}

	public Duration retryAfter() {
		return this.retryAfter;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
				"Code check-in is locked for this visit. Try again later or check in by GPS.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Too many attempts");
		return problem;
	}

}

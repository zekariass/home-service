package com.homeservice.api.billing;

import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Too many checkout or payment-link requests from one client, customer or link, too many lookups of
 * unknown payment-link tokens, or too many prompts to one phone number (429, with a
 * {@code Retry-After} header in whole seconds).
 */
public class PaymentRequestsThrottledException extends ErrorResponseException {

	private final Duration retryAfter;

	private final String diagnostic;

	public PaymentRequestsThrottledException(String diagnostic, Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS,
				ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later."), null);
		this.retryAfter = retryAfter;
		this.diagnostic = diagnostic;
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, (retryAfter.toMillis() + 999) / 1000)));
	}

	public Duration retryAfter() {
		return this.retryAfter;
	}

	@Override
	public String getMessage() {
		return "Payment requests throttled: " + this.diagnostic;
	}

}

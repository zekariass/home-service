package com.homeservice.api.promotions;

import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The customer tried more promotion codes this hour than {@code codeAttemptsPerHour} allows (429,
 * with a {@code Retry-After} header in whole seconds): stops codes being guessed.
 */
public class PromotionCodeAttemptsThrottledException extends ErrorResponseException {

	public PromotionCodeAttemptsThrottledException(Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS,
				ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later."), null);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, (retryAfter.toMillis() + 999) / 1000)));
	}

	@Override
	public String getMessage() {
		return "Promotion code attempts throttled";
	}

}

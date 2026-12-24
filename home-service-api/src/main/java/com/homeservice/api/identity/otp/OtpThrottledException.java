package com.homeservice.api.identity.otp;

import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Too many codes requested, too soon after the last one, or the phone is locked after too many
 * wrong codes. Answered with 429 and a {@code Retry-After} header in whole seconds.
 */
public class OtpThrottledException extends ErrorResponseException {

	private final Duration retryAfter;

	private OtpThrottledException(String detail, Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS, ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, detail), null);
		this.retryAfter = retryAfter;
		long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
	}

	static OtpThrottledException tooManyCodes(Duration retryAfter) {
		return new OtpThrottledException("Too many codes were requested. Try again later.", retryAfter);
	}

	static OtpThrottledException tooManyAttempts(Duration retryAfter) {
		return new OtpThrottledException("Too many codes were tried. Try again later.", retryAfter);
	}

	static OtpThrottledException locked(Duration retryAfter) {
		return new OtpThrottledException("Too many wrong codes. Try again later.", retryAfter);
	}

	public Duration getRetryAfter() {
		return retryAfter;
	}

}

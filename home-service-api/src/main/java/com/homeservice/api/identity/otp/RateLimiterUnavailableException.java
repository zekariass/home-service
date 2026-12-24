package com.homeservice.api.identity.otp;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The rate-limit counters cannot be reached, so sign-in is refused rather than left unlimited. The API answers 503. */
@ResponseStatus(code = HttpStatus.SERVICE_UNAVAILABLE, reason = "Sign-in is temporarily unavailable. Try again later.")
public class RateLimiterUnavailableException extends RuntimeException {

	public RateLimiterUnavailableException() {
		super("The rate limiter is unavailable");
	}

}

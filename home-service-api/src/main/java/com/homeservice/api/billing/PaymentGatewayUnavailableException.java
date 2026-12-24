package com.homeservice.api.billing;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The gateway did not answer, or answered with an error that leaves the outcome unknown. The
 * attempt stays {@link PaymentAttemptStatus#CREATED}: retrying with the same idempotency key asks
 * the gateway again with the same gateway idempotency key, so it never starts a second charge. The
 * API answers 503.
 */
@ResponseStatus(code = HttpStatus.SERVICE_UNAVAILABLE, reason = "The payment gateway is not available. Try again.")
public class PaymentGatewayUnavailableException extends RuntimeException {

	public PaymentGatewayUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}

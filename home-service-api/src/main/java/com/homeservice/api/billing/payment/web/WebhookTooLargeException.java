package com.homeservice.api.billing.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A webhook's body is longer than {@code home-service.payments.webhook-max-size}, by its declared
 * {@code Content-Length} or by the bytes actually sent. The API answers 413 and stores nothing.
 */
@ResponseStatus(code = HttpStatus.CONTENT_TOO_LARGE, reason = "The webhook body is too large.")
class WebhookTooLargeException extends RuntimeException {

	WebhookTooLargeException() {
		super("Payment webhook body exceeds the configured maximum size");
	}

}

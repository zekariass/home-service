package com.homeservice.api.billing.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The gateway's event ID is already stored for another market
 * ({@link com.homeservice.api.shared.inbox.WebhookMarketConflictException}). Retrying cannot succeed,
 * so the API answers 409 rather than 500, and the problem names neither the other market nor the
 * stored message.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The webhook event ID is already used by another endpoint.")
class WebhookConflictException extends RuntimeException {

	WebhookConflictException(Throwable cause) {
		super("Payment webhook event ID already stored for another market", cause);
	}

}

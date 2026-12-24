package com.homeservice.api.billing.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No webhook endpoint for this gateway and market: the market does not exist or does not use the
 * gateway. The API answers 404.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No webhook endpoint for this gateway and market.")
class WebhookEndpointNotFoundException extends RuntimeException {

	WebhookEndpointNotFoundException() {
		super("No payment webhook endpoint for this gateway and market");
	}

}

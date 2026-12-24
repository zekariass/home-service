package com.homeservice.api.billing.payment.gateway;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * An inbound webhook is not genuine or not fresh: its signature is missing or wrong, or its signed
 * timestamp is outside the tolerance (a replay). Nothing is stored. The API answers 401. The message
 * says which check failed, never the signature or body.
 */
@ResponseStatus(code = HttpStatus.UNAUTHORIZED, reason = "The webhook signature or timestamp is not valid.")
public class WebhookRejectedException extends RuntimeException {

	public WebhookRejectedException(String message) {
		super(message);
	}

}

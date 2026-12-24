package com.homeservice.api.billing.payment.gateway;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** An inbound webhook's body cannot be read (not JSON, or no event ID). The API answers 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The webhook body cannot be read.")
public class MalformedWebhookException extends RuntimeException {

	public MalformedWebhookException(String message) {
		super(message);
	}

}

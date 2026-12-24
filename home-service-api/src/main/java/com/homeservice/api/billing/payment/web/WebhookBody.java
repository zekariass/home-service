package com.homeservice.api.billing.payment.web;

/**
 * A webhook's body, exactly the bytes received, at most {@code home-service.payments.webhook-max-size}
 * long ({@link WebhookBodyConverter}). Its signature is over these bytes, so they are never parsed and
 * written again before they are verified. It has no bean properties on purpose: the gateway's format
 * is documented in the contract, not derived from this class.
 */
final class WebhookBody {

	private final byte[] bytes;

	WebhookBody(byte[] bytes) {
		this.bytes = bytes.clone();
	}

	/** A copy of the bytes received. */
	byte[] bytes() {
		return this.bytes.clone();
	}

}

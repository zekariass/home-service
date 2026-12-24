package com.homeservice.api.billing.payment.gateway;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * An inbound webhook as received, before it is checked.
 *
 * @param marketCode the market the endpoint names, whose signing secret must verify it
 * @param headers the request headers, names in lower case (first value of each)
 * @param body the raw body, exactly as received: signatures are over these bytes
 * @param receivedAt when it arrived
 * @param tolerance how far its signed timestamp may be from {@code receivedAt}
 */
public record WebhookRequest(String marketCode, Map<String, String> headers, byte[] body, Instant receivedAt,
		Duration tolerance) {

	public WebhookRequest {
		Objects.requireNonNull(marketCode, "marketCode");
		headers = Map.copyOf(headers);
		Objects.requireNonNull(body, "body");
		Objects.requireNonNull(receivedAt, "receivedAt");
		Objects.requireNonNull(tolerance, "tolerance");
	}

	/** Without the headers and body. */
	@Override
	public String toString() {
		return "WebhookRequest[marketCode=" + marketCode + ", bytes=" + body.length + "]";
	}

}

package com.homeservice.api.billing.payment.gateway;

import java.util.Map;
import java.util.Objects;

/**
 * A webhook whose signature and timestamp checked out.
 *
 * @param externalEventId the gateway's own ID for this event, the same on every redelivery
 * @param headers the headers to store with it (names in lower case); never credentials
 */
public record VerifiedWebhook(String externalEventId, Map<String, String> headers) {

	public VerifiedWebhook {
		Objects.requireNonNull(externalEventId, "externalEventId");
		headers = Map.copyOf(headers);
	}

}

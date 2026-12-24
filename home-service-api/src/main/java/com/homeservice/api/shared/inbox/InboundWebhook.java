package com.homeservice.api.shared.inbox;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * A webhook as received, before it is stored.
 *
 * @param source who sent it, for example {@code chapa}; selects the {@link WebhookHandler}
 * @param externalEventId the sender's ID for the event; with the source, identifies duplicates
 * @param headers the request headers worth keeping (names are stored in lower case)
 * @param payload the request body, unchanged
 */
public record InboundWebhook(String source, String externalEventId, Map<String, String> headers, String payload) {

	public InboundWebhook {
		if (source.isBlank()) {
			throw new IllegalArgumentException("source must not be blank");
		}
		if (externalEventId.isBlank()) {
			throw new IllegalArgumentException("externalEventId must not be blank");
		}
		TreeMap<String, String> normalised = new TreeMap<>();
		headers.forEach((name, value) -> normalised.put(name.toLowerCase(Locale.ROOT), value));
		headers = Map.copyOf(normalised);
	}

	public InboundWebhook withHeaders(Map<String, String> headers) {
		return new InboundWebhook(source, externalEventId, headers, payload);
	}

	public InboundWebhook withPayload(String payload) {
		return new InboundWebhook(source, externalEventId, headers, payload);
	}

}

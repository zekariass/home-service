package com.homeservice.api.shared.inbox;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A webhook as received, before it is stored.
 *
 * @param source who sent it, for example {@code chapa}; selects the {@link WebhookHandler}
 * @param externalEventId the sender's own ID for this one event (its event or delivery ID), the
 *     same on every redelivery; with the source, identifies duplicates. Never a payment or
 *     transaction reference: one transaction produces several events (success, refund,
 *     reversal), and keying them by the reference would drop all but the first.
 * @param headers the request headers worth keeping (names are stored in lower case)
 * @param payload the request body, decoded as text by the controller. The adapter decodes it with
 *     the charset the sender declares (UTF-8 for the JSON gateways in scope); the inbox stores this
 *     string, after redaction, so the stored body is the decoded text, not the exact received
 *     bytes. The payload hash is taken over its UTF-8 encoding, before redaction
 * @param marketId the market the webhook belongs to, required. The gateway adapter (P0.28)
 *     resolves it before storing, from the endpoint or the credentials that verified the request;
 *     the handler runs in it. It cannot be left to the handler: the handler runs inside a
 *     transaction, where a market scope can no longer be entered. A webhook whose market the
 *     adapter cannot tell is rejected, not stored.
 */
public record InboundWebhook(String source, String externalEventId, Map<String, String> headers, String payload,
		UUID marketId) {

	public InboundWebhook {
		Objects.requireNonNull(marketId, "marketId: the adapter must resolve the webhook's market before storing it");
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
		return new InboundWebhook(source, externalEventId, headers, payload, marketId);
	}

	public InboundWebhook withPayload(String payload) {
		return new InboundWebhook(source, externalEventId, headers, payload, marketId);
	}

}

package com.homeservice.api.shared.inbox;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A stored webhook, as handlers see it.
 *
 * @param id the message's ID
 * @param source who sent it
 * @param externalEventId the sender's ID for the event
 * @param marketId the market the handler runs in, or {@code null} if the adapter could not tell
 * @param headers the stored (redacted) headers, names in lower case
 * @param payload the stored (redacted) body
 * @param receivedAt when it was stored
 * @param status where it is in its life
 * @param attempts how many times the handler has run (successfully or not)
 * @param lastError the last failure, if any
 * @param processedAt when the handler succeeded
 */
public record WebhookMessage(UUID id, String source, String externalEventId, @Nullable UUID marketId,
		Map<String, String> headers,
		String payload, Instant receivedAt, WebhookStatus status, int attempts, @Nullable String lastError,
		@Nullable Instant processedAt) {

	public WebhookMessage {
		headers = Map.copyOf(headers);
	}

}

package com.homeservice.api.shared.inbox;

import java.util.Optional;
import java.util.UUID;

/** Stores inbound webhooks for asynchronous processing. */
public interface WebhookInbox {

	/**
	 * Redacts and stores a webhook, unless the same source and external event ID is already
	 * stored, and returns quickly: processing happens later, on a worker. Joins the caller's
	 * transaction if there is one; the webhook is safe once that commits.
	 */
	WebhookReceipt store(InboundWebhook webhook);

	Optional<WebhookMessage> find(UUID messageId);

	Optional<WebhookMessage> find(String source, String externalEventId);

}

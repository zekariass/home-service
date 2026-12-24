package com.homeservice.api.shared.inbox;

import java.util.Optional;
import java.util.UUID;

/**
 * Stores inbound webhooks for asynchronous processing, and reads them back.
 * <p>
 * <b>Market scoping.</b> {@link #store} takes the market from the webhook, which the adapter
 * resolved. The reads see only the current market's messages ({@code MarketScope.require()}),
 * like every JDBC query (AGENTS.md section 6), and throw {@code MarketScopeRequiredException}
 * outside a market scope. There is no cross-market read.
 */
public interface WebhookInbox {

	/**
	 * Redacts and stores a webhook, unless the same source and external event ID is already
	 * stored, and returns quickly: processing happens later, on a worker. Joins the caller's
	 * transaction if there is one; the webhook is safe once that commits. A duplicate whose body
	 * differs from the stored one is logged and flagged in the receipt, and its body is dropped.
	 * <p>
	 * The duplicate check is the only lookup that is not limited to the webhook's market, because
	 * the ID is unique per source: it returns the earlier message only if it is in the same
	 * market, and otherwise throws without revealing anything about it.
	 *
	 * @throws WebhookMarketConflictException if the source and event ID are stored for another
	 *     market
	 */
	WebhookReceipt store(InboundWebhook webhook);

	/** The current market's message with this ID. */
	Optional<WebhookMessage> find(UUID messageId);

	/** The current market's message with this source and external event ID. */
	Optional<WebhookMessage> find(String source, String externalEventId);

}

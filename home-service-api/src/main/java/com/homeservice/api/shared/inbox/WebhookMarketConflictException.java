package com.homeservice.api.shared.inbox;

/**
 * A webhook arrived with a source and external event ID that are already stored for another
 * market. The inbox neither stores it nor says which message or market holds the ID: market data
 * is never read across markets. It points at an adapter that resolved the wrong market, or a
 * source name shared by several markets' gateway accounts (use one source per account instead).
 */
public class WebhookMarketConflictException extends IllegalStateException {

	WebhookMarketConflictException(String source, String externalEventId) {
		super("Webhook " + source + " " + externalEventId + " is already stored for another market");
	}

}

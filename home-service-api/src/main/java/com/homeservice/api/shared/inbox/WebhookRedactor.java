package com.homeservice.api.shared.inbox;

/**
 * Removes or masks sensitive fields of one source's webhooks before they are stored (Design
 * §10.10: raw payloads are kept for audit, with sensitive fields redacted). Register as a Spring
 * bean; several redactors for one source run in {@code @Order}. Credential headers are removed
 * before any redactor runs.
 */
public interface WebhookRedactor {

	/** The source whose webhooks this redactor handles. */
	String source();

	/** Returns the webhook to store. Must keep the source, external event ID and market unchanged. */
	InboundWebhook redact(InboundWebhook webhook);

}

package com.homeservice.api.shared.inbox;

/**
 * Processes the stored webhooks of one source. Register an implementation as a Spring bean in the
 * module that owns the integration; each source has exactly one handler.
 * <p>
 * {@link #handle} runs inside the transaction that marks the message processed. Throwing rolls
 * back its changes and schedules a retry.
 */
public interface WebhookHandler {

	/** The source this handler processes, for example {@code chapa}. */
	String source();

	void handle(WebhookMessage message);

}

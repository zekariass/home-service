package com.homeservice.api.communications;

/**
 * Where a delivery (one notification on one channel) is in its life. Every change goes through the
 * {@code communications.delivery} transition table and is recorded in the status history.
 * <p>
 * A delivery is committed {@code PENDING} before the channel adapter is called, and each attempt is
 * claimed (and committed) before the call, so a redelivered event or a second API instance never
 * sends it again. An attempt whose outcome is unknown (the process stopped during the call) is
 * repeated only when the provider drops repeats with the same idempotency key; otherwise the
 * delivery is {@code FAILED} with reason {@code outcome-unknown}, for a person to check.
 */
public enum DeliveryStatus {

	/** Committed, not yet accepted by the provider. */
	PENDING,

	/** Accepted by the provider. */
	SENT,

	/** The provider confirmed delivery to the device or inbox. */
	DELIVERED,

	/** Given up: a permanent failure, retries exhausted, outcome unknown, or undeliverable. */
	FAILED,

	/** A temporary failure; another attempt is scheduled. */
	RETRYING

}

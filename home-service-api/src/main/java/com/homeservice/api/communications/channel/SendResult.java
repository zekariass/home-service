package com.homeservice.api.communications.channel;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A provider's answer to one send. Reasons are short codes (for example {@code rate-limited},
 * {@code invalid-number}), never message text or addresses.
 */
public sealed interface SendResult {

	static SendResult accepted(@Nullable String providerMessageId) {
		return new Accepted(providerMessageId);
	}

	static SendResult temporaryFailure(String reason) {
		return new TemporaryFailure(reason);
	}

	static SendResult permanentFailure(String reason) {
		return new PermanentFailure(reason);
	}

	/** The provider took the message. */
	record Accepted(@Nullable String providerMessageId) implements SendResult {

	}

	/** The provider did not take the message, and a later attempt may succeed. */
	record TemporaryFailure(String reason) implements SendResult {

		public TemporaryFailure {
			Objects.requireNonNull(reason, "reason");
		}

	}

	/** The provider did not take the message, and never will (for example an invalid number). */
	record PermanentFailure(String reason) implements SendResult {

		public PermanentFailure {
			Objects.requireNonNull(reason, "reason");
		}

	}

}

package com.homeservice.api.shared.timers;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A stored timer, as handlers and listings see it.
 *
 * @param id the timer's ID
 * @param target the record it is about
 * @param action the handler it runs
 * @param marketId the market the handler runs in: the current market when it was scheduled, or
 *     {@code null} for a timer scheduled through {@link Timers#platformWide()}
 * @param payload the handler's data
 * @param idempotencyKey the key it was scheduled with, if any
 * @param dueAt when it was due
 * @param status where it is in its life
 * @param attempts how many times the handler has run (successfully or not)
 * @param nextAttemptAt when it runs next, while {@link TimerStatus#SCHEDULED}
 * @param lastError the last failure, if any
 * @param createdAt when it was scheduled
 * @param firedAt when the handler succeeded
 * @param cancelledAt when it was cancelled
 */
public record Timer(UUID id, TimerTarget target, String action, @Nullable UUID marketId, Map<String, String> payload,
		@Nullable String idempotencyKey, Instant dueAt, TimerStatus status, int attempts, Instant nextAttemptAt,
		@Nullable String lastError, Instant createdAt, @Nullable Instant firedAt, @Nullable Instant cancelledAt) {

	public Timer {
		payload = Map.copyOf(payload);
	}

}

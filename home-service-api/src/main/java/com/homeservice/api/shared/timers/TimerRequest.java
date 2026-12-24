package com.homeservice.api.shared.timers;

import java.time.Instant;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * A timer to schedule.
 *
 * @param target the record the timer is about
 * @param action the {@link TimerHandler#action()} to run, for example {@code booking.offer.expire}
 * @param dueAt when it is due
 * @param payload small, flat data for the handler; IDs and codes, never personal data
 * @param idempotencyKey optional: scheduling again with the same key returns the existing timer
 *     instead of creating a second one (Design §15.5, "reminder scheduling is idempotent per
 *     billing event"). Prefix it with the action to keep keys unique across modules.
 */
public record TimerRequest(TimerTarget target, String action, Instant dueAt, Map<String, String> payload,
		@Nullable String idempotencyKey) {

	public TimerRequest {
		if (action.isBlank()) {
			throw new IllegalArgumentException("action must not be blank");
		}
		if (idempotencyKey != null && idempotencyKey.isBlank()) {
			throw new IllegalArgumentException("idempotencyKey must not be blank when given");
		}
		payload = Map.copyOf(payload);
	}

	public static TimerRequest of(TimerTarget target, String action, Instant dueAt) {
		return new TimerRequest(target, action, dueAt, Map.of(), null);
	}

	public TimerRequest withPayload(Map<String, String> payload) {
		return new TimerRequest(target, action, dueAt, payload, idempotencyKey);
	}

	public TimerRequest withIdempotencyKey(String idempotencyKey) {
		return new TimerRequest(target, action, dueAt, payload, idempotencyKey);
	}

}

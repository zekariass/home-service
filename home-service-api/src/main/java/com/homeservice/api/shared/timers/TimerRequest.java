package com.homeservice.api.shared.timers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * A timer to schedule. Scheduled through {@link Timers}, it belongs to the current market
 * ({@code MarketScope}), which is required, and its handler runs in that market; scheduled through
 * {@link Timers#platformWide()}, it belongs to no market.
 *
 * @param target the record the timer is about
 * @param action the {@link TimerHandler#action()} to run, for example {@code booking.offer.expire}
 * @param dueAt when it is due; kept to the microsecond, the precision PostgreSQL stores. With an
 *     idempotency key, take it from stored data, not from a fresh {@code clock.instant()}: a
 *     repeat is compared to the stored due time exactly
 * @param payload small, flat data for the handler; IDs and codes, never personal data
 * @param idempotencyKey optional name of one logical deadline, unique across all timers, for
 *     example {@code billing.invoice.reminder:<invoice id>:1}. Scheduling again with the same key
 *     returns the timer that already has it, in whatever status it is now, instead of creating a
 *     second one (Design §15.5, "reminder scheduling is idempotent per billing event"); see
 *     {@link Timers#schedule}. A key is used once for ever: to schedule a new deadline for the same
 *     record after the first one fired, use a new key (for example a higher generation number).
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
		dueAt = storedPrecision(dueAt);
	}

	/** {@code instant} truncated to the microsecond, as PostgreSQL stores it. */
	static Instant storedPrecision(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS);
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

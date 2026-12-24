package com.homeservice.api.shared.timers;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Schedules, cancels and lists durable timers. Every method joins the caller's transaction (or
 * starts one), so a timer scheduled or cancelled in a transaction that rolls back is not.
 */
public interface Timers {

	/**
	 * Schedules a timer and returns its ID. With an idempotency key that is already used, returns
	 * the existing timer's ID and changes nothing.
	 *
	 * @throws IllegalArgumentException if the payload is larger than allowed
	 */
	UUID schedule(TimerRequest request);

	/**
	 * Cancels a scheduled timer. Returns {@code false} if it is not scheduled any more (fired,
	 * cancelled, dead or unknown). A timer whose handler is running at that moment is not
	 * cancelled: the call waits for the handler's transaction and then returns {@code false}.
	 */
	boolean cancel(UUID timerId);

	/** Cancels every scheduled timer of {@code action} for {@code target}, and returns how many. */
	int cancel(TimerTarget target, String action);

	Optional<Timer> find(UUID timerId);

	/** Every timer of a record, in any status, oldest due first. */
	List<Timer> findByTarget(TimerTarget target);

	/** Scheduled timers due at or before {@code asOf}, oldest first, at most {@code limit}. */
	List<Timer> findDue(Instant asOf, int limit);

}

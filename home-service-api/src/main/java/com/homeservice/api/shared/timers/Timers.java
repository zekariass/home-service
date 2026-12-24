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
	 * Schedules a timer and returns it.
	 * <p>
	 * With an idempotency key that is already used, nothing changes and the timer that has the key
	 * is returned <em>as it is now</em>: possibly already {@link TimerStatus#FIRED fired},
	 * {@link TimerStatus#CANCELLED cancelled} or {@link TimerStatus#DEAD dead}, so check
	 * {@link Timer#status()}. To bring back a cancelled timer (the invoice was paid, then the
	 * payment was reversed), call {@link #reschedule}.
	 *
	 * @throws TimerKeyConflictException if the key belongs to a timer with another target, action
	 *     or due time: a repeated request must be identical, and a changed deadline is rescheduled
	 * @throws IllegalArgumentException if the payload is larger than allowed
	 */
	Timer schedule(TimerRequest request);

	/**
	 * Moves a timer to a new due time and makes it {@link TimerStatus#SCHEDULED scheduled} again,
	 * with its attempts reset. Works on scheduled, cancelled and dead timers; it keeps the timer's
	 * ID, payload and idempotency key.
	 *
	 * @throws IllegalStateException if the timer has fired (a fired deadline is done; schedule a
	 *     new timer with a new key) or is firing at this moment
	 * @throws IllegalArgumentException if there is no such timer
	 */
	Timer reschedule(UUID timerId, Instant dueAt);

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

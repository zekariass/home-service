package com.homeservice.api.shared.timers;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Schedules, cancels and lists durable timers. Every method joins the caller's transaction (or
 * starts one), so a timer scheduled or cancelled in a transaction that rolls back is not.
 * <p>
 * <b>Market scoping.</b> This interface works on the timers of the current market
 * ({@code MarketScope}): a timer is scheduled in it, and finding, listing, rescheduling and
 * cancelling see only its timers. Outside a market scope every method throws
 * {@code MarketScopeRequiredException}; there is no implicit "no market". Timers that belong to no
 * market (platform housekeeping) are reached only through {@link #platformWide()}.
 */
public interface Timers {

	/**
	 * Schedules a timer in the current market and returns it.
	 * <p>
	 * With an idempotency key that is already used, nothing changes and the timer that has the key
	 * is returned <em>as it is now</em>: possibly already {@link TimerStatus#FIRED fired},
	 * {@link TimerStatus#CANCELLED cancelled} or {@link TimerStatus#DEAD dead}, so check
	 * {@link Timer#status()}. To bring back a cancelled timer (the invoice was paid, then the
	 * payment was reversed), call {@link #reschedule}.
	 * <p>
	 * A repeat must be identical, and the due time is compared exactly (to the microsecond). Derive
	 * {@link TimerRequest#dueAt()} from stored data (the invoice's due date, the offer's expiry),
	 * never from a fresh {@code clock.instant()}: a retried request that recomputes "now plus 24
	 * hours" asks for another due time and is rejected as a conflict.
	 *
	 * @throws TimerKeyConflictException if the key belongs to a timer with another target, action,
	 *     due time or market: a repeated request must be identical, and a changed deadline is
	 *     rescheduled
	 * @throws IllegalArgumentException if the payload is larger than allowed
	 */
	Timer schedule(TimerRequest request);

	/**
	 * Moves a timer to a new due time and makes it {@link TimerStatus#SCHEDULED scheduled} again,
	 * with its attempts reset. Works on scheduled, cancelled and dead timers; it keeps the timer's
	 * ID, payload and idempotency key. If the timer's handler is running at that moment, the call
	 * waits for the handler's transaction to finish, and then fails because the timer has fired.
	 *
	 * @throws IllegalStateException if the timer has fired (a fired deadline is done; schedule a
	 *     new timer with a new key)
	 * @throws IllegalArgumentException if there is no such timer in this market
	 */
	Timer reschedule(UUID timerId, Instant dueAt);

	/**
	 * Cancels a scheduled timer. Returns {@code false} if it is not scheduled any more (fired,
	 * cancelled, dead, unknown or another market's). A timer whose handler is running at that
	 * moment is not cancelled: the call waits for the handler's transaction (as long as the
	 * handler takes) and then returns {@code false}.
	 */
	boolean cancel(UUID timerId);

	/**
	 * Cancels every scheduled timer of {@code action} for {@code target}, and returns how many. Like
	 * {@link #cancel(UUID)}, it waits for a handler that is running on one of them.
	 */
	int cancel(TimerTarget target, String action);

	Optional<Timer> find(UUID timerId);

	/** Every timer of a record, in any status, oldest due first. */
	List<Timer> findByTarget(TimerTarget target);

	/** Scheduled timers due at or before {@code asOf}, oldest first, at most {@code limit}. */
	List<Timer> findDue(Instant asOf, int limit);

	/**
	 * The same operations on platform-wide timers: those of no market, whose handlers run without a
	 * market scope. They are for platform housekeeping only; business deadlines always belong to a
	 * market. This view never sees market timers, and the market view never sees these. It works
	 * with or without a current market.
	 */
	Timers platformWide();

}

package com.homeservice.api.shared.timers;

/**
 * Runs the timers of one action. Register an implementation as a Spring bean in the module that
 * owns the action; each action has exactly one handler.
 * <p>
 * {@link #handle} runs inside the transaction that marks the timer fired (see the package
 * documentation for what that means for the handler). Throwing rolls back the handler's changes
 * and schedules a retry.
 * <p>
 * <b>Keep it short, and keep outside calls out.</b> While the handler runs, its transaction holds
 * the item's row lock and a database connection. Spring's transaction timeout
 * ({@code execution-timeout}) is checked only when a statement runs: it does not interrupt a slow
 * HTTP or SMS call, it only makes the next statement after the deadline fail (at the latest the
 * final "done" update), which rolls the handler back and schedules a retry. So a call that hangs
 * for ten minutes holds the lock and the connection for ten minutes, and a concurrent
 * {@code cancel()} waits that long. The lease does not help either: other instances skip a locked
 * row whether or not its lease has run out. Make outside calls through a dispatch record or an
 * event listener instead, or give them a client timeout well below the execution timeout.
 * {@link Timers#reschedule} on the same timer waits in the same way.
 * <p>
 * <b>What the lock covers.</b> The row lock, and the "fired exactly once" guarantee, cover only the
 * handler's own transaction. Work the handler starts in a {@code REQUIRES_NEW} transaction commits
 * on its own and is not rolled back with a failed attempt, and work it hands to another thread
 * ({@code @Async}, an executor) runs outside the lock and may run again on a retry. Keep both out
 * of handlers, or make them idempotent.
 */
public interface TimerHandler {

	/** The action this handler runs, for example {@code booking.offer.expire}. */
	String action();

	/** Does the timer's work. Must re-check the target's current state first. */
	void handle(Timer timer);

}

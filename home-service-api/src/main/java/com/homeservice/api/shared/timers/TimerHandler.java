package com.homeservice.api.shared.timers;

/**
 * Runs the timers of one action. Register an implementation as a Spring bean in the module that
 * owns the action; each action has exactly one handler.
 * <p>
 * {@link #handle} runs inside the transaction that marks the timer fired (see the package
 * documentation for what that means for the handler). Throwing rolls back the handler's changes
 * and schedules a retry.
 */
public interface TimerHandler {

	/** The action this handler runs, for example {@code booking.offer.expire}. */
	String action();

	/** Does the timer's work. Must re-check the target's current state first. */
	void handle(Timer timer);

}

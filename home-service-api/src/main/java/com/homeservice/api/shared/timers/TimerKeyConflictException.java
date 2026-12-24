package com.homeservice.api.shared.timers;

/**
 * An idempotency key was used for a different timer: another target, action, due time or market
 * than the timer that already has the key. Usually a bug in the caller's key, or a changed deadline that
 * should have been {@linkplain Timers#reschedule rescheduled}.
 */
public class TimerKeyConflictException extends IllegalStateException {

	private final Timer existing;

	TimerKeyConflictException(TimerRequest request, Timer existing) {
		super("idempotency key '" + request.idempotencyKey() + "' already belongs to timer " + existing.id() + " ("
				+ existing.target().type() + " " + existing.target().id() + ", " + existing.action() + ", due "
				+ existing.dueAt() + ", " + existing.status() + "); requested " + request.target().type() + " "
				+ request.target().id() + ", " + request.action() + ", due " + request.dueAt());
		this.existing = existing;
	}

	/** The timer that already has the key. */
	public Timer existing() {
		return existing;
	}

}

package com.homeservice.api.shared.timers;

/** The life of a timer. Only {@link #SCHEDULED} timers fire. */
public enum TimerStatus {

	/** Waiting for its due time, or for its next attempt after a failure. */
	SCHEDULED,

	/** The handler ran successfully. Final. */
	FIRED,

	/** Cancelled before it fired. Final. */
	CANCELLED,

	/** The handler failed on every allowed attempt. Final; needs a person to look at it. */
	DEAD

}

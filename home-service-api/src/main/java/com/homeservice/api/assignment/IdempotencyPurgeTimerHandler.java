package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Deletes the market's expired Idempotency-Keys ({@link AssignmentIdempotency}), one timer for each
 * hour in which keys expire, in the timer's market and transaction.
 */
@Component
class IdempotencyPurgeTimerHandler implements TimerHandler {

	private final AssignmentIdempotency idempotency;

	IdempotencyPurgeTimerHandler(AssignmentIdempotency idempotency) {
		this.idempotency = idempotency;
	}

	@Override
	public String action() {
		return AssignmentIdempotency.PURGE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.idempotency.purge();
	}

}

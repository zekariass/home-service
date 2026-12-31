package com.homeservice.api.fulfilment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Deletes the market's expired Idempotency-Keys ({@link FulfilmentIdempotency}), one timer for each
 * hour in which keys expire, in the timer's market and transaction.
 */
@Component
class FulfilmentIdempotencyPurgeTimerHandler implements TimerHandler {

	private final FulfilmentIdempotency idempotency;

	FulfilmentIdempotencyPurgeTimerHandler(FulfilmentIdempotency idempotency) {
		this.idempotency = idempotency;
	}

	@Override
	public String action() {
		return FulfilmentIdempotency.PURGE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.idempotency.purge();
	}

}

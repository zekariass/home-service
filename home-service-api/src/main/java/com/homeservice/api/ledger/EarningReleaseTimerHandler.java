package com.homeservice.api.ledger;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Releases an earning at the end of its dispute window ({@value EarningsService#RELEASE_ACTION},
 * scheduled when the earning is recorded, due at its stored {@code availableAt}), in the timer's
 * market and transaction: PENDING -release-> AVAILABLE as SYSTEM, unless a hold or a waiting
 * reversal request stops it (then the hold's or the request's end releases it). It re-checks the
 * earning under a try-lock and throws to be retried while a request holds the earning.
 */
@Component
class EarningReleaseTimerHandler implements TimerHandler {

	private final EarningsService earnings;

	EarningReleaseTimerHandler(EarningsService earnings) {
		this.earnings = earnings;
	}

	@Override
	public String action() {
		return EarningsService.RELEASE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.earnings.releaseOnTimer(timer.target().id());
	}

}

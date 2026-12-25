package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Expires a hold at its {@code expiresAt} ({@code assignment.hold-expiry:<holdId>}, HOLDS). The
 * timer's row is the handler's step 0; it then takes the provider's lock (step 3), whose lazy expiry
 * ends the hold. A hold that is no longer ACTIVE is left alone, so ending a hold never needs to
 * cancel this timer.
 */
@Component
class HoldExpiryTimerHandler implements TimerHandler {

	private final ProviderHolds holds;

	HoldExpiryTimerHandler(ProviderHolds holds) {
		this.holds = holds;
	}

	@Override
	public String action() {
		return ProviderHolds.EXPIRE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.holds.expire(timer.target().id());
	}

}

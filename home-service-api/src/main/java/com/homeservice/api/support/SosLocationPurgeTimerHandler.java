package com.homeservice.api.support;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The end of an SOS location's retention ({@link SosAlertService#purgeLocation}, Q7): short, deletes
 * the coordinates under the alert's row lock, taken without waiting.
 */
@Component
class SosLocationPurgeTimerHandler implements TimerHandler {

	private final SosAlertService alerts;

	SosLocationPurgeTimerHandler(SosAlertService alerts) {
		this.alerts = alerts;
	}

	@Override
	public String action() {
		return SosAlertService.PURGE_LOCATION_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.alerts.purgeLocation(timer.target().id());
	}

}

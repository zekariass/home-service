package com.homeservice.api.support;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The escalation time of an SOS alert ({@link SosAlertService#escalate}, Q14): short, re-checks the
 * alert under its row lock, taken without waiting.
 */
@Component
class SosEscalationTimerHandler implements TimerHandler {

	private final SosAlertService alerts;

	SosEscalationTimerHandler(SosAlertService alerts) {
		this.alerts = alerts;
	}

	@Override
	public String action() {
		return SosAlertService.ESCALATE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.alerts.escalate(timer.target().id());
	}

}

package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Deletes a request target booking did not forget, {@code requestTargetRetentionDays} after it was
 * last recorded (assignment.yaml, MODULE DEPENDENCIES; Q12), or schedules the next check when it was
 * recorded again meanwhile.
 */
@Component
class RequestTargetPurgeTimerHandler implements TimerHandler {

	private final CandidateTargets targets;

	RequestTargetPurgeTimerHandler(CandidateTargets targets) {
		this.targets = targets;
	}

	@Override
	public String action() {
		return CandidateTargets.PURGE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.targets.purgeIfExpired(timer.target().id());
	}

}

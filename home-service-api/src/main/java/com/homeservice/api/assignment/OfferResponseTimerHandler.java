package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * An offer's respondBy: an open offer without an answer expires (RESPONSE_WINDOW_PASSED). It re-checks the assignment under its staffing record's lock and does nothing if it moved on.
 */
@Component
class OfferResponseTimerHandler implements TimerHandler {

	private final AssignmentService assignments;

	OfferResponseTimerHandler(AssignmentService assignments) {
		this.assignments = assignments;
	}

	@Override
	public String action() {
		return AssignmentService.RESPONSE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.assignments.responseDue(timer.target().id());
	}

}

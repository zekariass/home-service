package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The end of the quiet hours: an OFFERED assignment's response window opens (AWAITING_RESPONSE). It re-checks the assignment under its staffing record's lock and does nothing if it moved on.
 */
@Component
class OfferWindowOpenTimerHandler implements TimerHandler {

	private final AssignmentService assignments;

	OfferWindowOpenTimerHandler(AssignmentService assignments) {
		this.assignments = assignments;
	}

	@Override
	public String action() {
		return AssignmentService.WINDOW_OPEN_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.assignments.windowOpenDue(timer.target().id());
	}

}

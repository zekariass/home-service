package com.homeservice.api.assignment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The deadline of a candidate hold: a CANDIDATE_IDENTIFIED assignment whose hold ended lapses
 * (EXPIRED, CANDIDATE_HOLD_LAPSED). It re-checks the assignment under its staffing record's lock
 * and does nothing if it moved on.
 */
@Component
class CandidateHoldTimerHandler implements TimerHandler {

	private final AssignmentService assignments;

	CandidateHoldTimerHandler(AssignmentService assignments) {
		this.assignments = assignments;
	}

	@Override
	public String action() {
		return AssignmentService.CANDIDATE_HOLD_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.assignments.candidateHoldDue(timer.target().id());
	}

}

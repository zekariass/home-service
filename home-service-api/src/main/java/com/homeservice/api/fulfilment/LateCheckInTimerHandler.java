package com.homeservice.api.fulfilment;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Raises the late check-in alert ({@code fulfilment.late-check-in:<occurrenceId>}, LATE CHECK-IN), in
 * the timer's market and transaction. The timer's row is step 0; the handler re-checks the visit
 * under its lock, so a check-in never needs to cancel this timer.
 */
@Component
class LateCheckInTimerHandler implements TimerHandler {

	private final VisitRecords records;

	LateCheckInTimerHandler(VisitRecords records) {
		this.records = records;
	}

	@Override
	public String action() {
		return VisitRecords.LATE_CHECK_IN_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.records.lateCheckIn(timer.target().id());
	}

}

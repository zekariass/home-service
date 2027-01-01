package com.homeservice.api.support;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The due and block deadlines of a first-visit review ({@link FirstVisitReviewService#check}): short,
 * re-checks the review under its row lock, taken without waiting.
 */
@Component
class FirstVisitReviewTimerHandler implements TimerHandler {

	private final FirstVisitReviewService reviews;

	FirstVisitReviewTimerHandler(FirstVisitReviewService reviews) {
		this.reviews = reviews;
	}

	@Override
	public String action() {
		return FirstVisitReviewService.CHECK_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.reviews.check(timer.target().id());
	}

}

package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Publishes a provider's rating summary at its slot ({@code fulfilment.rating-summary-publication}),
 * in the timer's market and transaction ({@link RatingSummaries#publish}). It only try-locks the
 * provider's (R) lock, and throws to retry while a rating change holds it.
 */
@Component
class RatingSummaryTimerHandler implements TimerHandler {

	private final RatingSummaries summaries;

	private final Clock clock;

	RatingSummaryTimerHandler(RatingSummaries summaries, Clock clock) {
		this.summaries = summaries;
		this.clock = clock;
	}

	@Override
	public String action() {
		return RatingSummaries.ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.summaries.publish(timer.target().id(), LocalDate.parse(timer.payload().get(RatingSummaries.SLOT_DATE)),
				this.clock.instant());
	}

}

package com.homeservice.api.assignment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.access.FirstVisitReviewOverdue;
import com.homeservice.api.shared.access.MeetAndGreetStatusChanged;
import com.homeservice.api.shared.access.SafeguardingClearanceLapsed;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Assignment's reaction to a revoked meet-and-greet (support.yaml Q9): the provider's work with the
 * household that the clearance no longer covers ends ({@link AssignmentReactions#safeguardingRevoked});
 * and to a clearance lapsed by time, treated the same way for every household, on visits from the
 * lapse day ({@link AssignmentReactions#safeguardingLapsed}; owner decision 2027-01-01); and to a
 * first-visit review past its block time, for the household in the category
 * ({@link AssignmentReactions#firstVisitReviewOverdue}; decided 2027-01-01).
 * Runs in the event's market, entered before its own transaction, recorded with
 * {@link ProcessedEvents}; a busy lock fails it, and it is delivered again.
 */
@Component
class SafeguardingListeners {

	static final String CONSUMER = "assignment.safeguarding-revoked";

	static final String LAPSE_CONSUMER = "assignment.safeguarding-lapsed";

	static final String OVERDUE_CONSUMER = "assignment.first-visit-review-overdue";

	private final ProcessedEvents processed;

	private final AssignmentReactions reactions;

	SafeguardingListeners(ProcessedEvents processed, AssignmentReactions reactions) {
		this.processed = processed;
		this.reactions = reactions;
	}

	@ApplicationModuleListener
	void on(MeetAndGreetStatusChanged event) {
		if (!MeetAndGreetStatusChanged.REVOKED.equals(event.to())) {
			return;
		}
		this.processed.processOnce(CONSUMER, event,
				() -> this.reactions.safeguardingRevoked(event.providerId(), event.customerId()));
	}

	@ApplicationModuleListener
	void on(SafeguardingClearanceLapsed event) {
		this.processed.processOnce(LAPSE_CONSUMER, event,
				() -> this.reactions.safeguardingLapsed(event.providerId(), event.lapsedAt()));
	}

	@ApplicationModuleListener
	void on(FirstVisitReviewOverdue event) {
		this.processed.processOnce(OVERDUE_CONSUMER, event,
				() -> this.reactions.firstVisitReviewOverdue(event.providerId(), event.customerId()));
	}

}

package com.homeservice.api.support;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.AssignmentStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Support's reaction to assignment's status changes (support.yaml FIRST-VISIT REVIEWS): an ACCEPTED
 * assignment may get its first-visit review, and a CANCELLED or RELEASED one cancels its PENDING
 * review ({@link FirstVisitReviewService}). Runs in the event's market, entered before its own
 * transaction, recorded with {@link ProcessedEvents}; decides on the records as they are now.
 */
@Component
class FirstVisitReviewListeners {

	static final String CONSUMER = "support.first-visit-reviews";

	private final ProcessedEvents processed;

	private final FirstVisitReviewService reviews;

	FirstVisitReviewListeners(ProcessedEvents processed, FirstVisitReviewService reviews) {
		this.processed = processed;
		this.reviews = reviews;
	}

	@ApplicationModuleListener
	void on(AssignmentStatusChanged event) {
		if (event.to() == AssignmentStatus.ACCEPTED) {
			this.processed.processOnce(CONSUMER, event,
					() -> this.reviews.accepted(event.assignmentId(), event.occurrenceId(), event.providerId()));
		}
		else if (event.to() == AssignmentStatus.CANCELLED || event.to() == AssignmentStatus.RELEASED) {
			this.processed.processOnce(CONSUMER, event, () -> this.reviews.assignmentEnded(event.assignmentId()));
		}
	}

}

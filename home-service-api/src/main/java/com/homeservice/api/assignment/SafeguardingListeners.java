package com.homeservice.api.assignment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.access.MeetAndGreetStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Assignment's reaction to a revoked meet-and-greet (support.yaml Q9): the provider's work with the
 * household that the clearance no longer covers ends ({@link AssignmentReactions#safeguardingRevoked}).
 * Runs in the event's market, entered before its own transaction, recorded with
 * {@link ProcessedEvents}; a busy lock fails it, and it is delivered again.
 */
@Component
class SafeguardingListeners {

	static final String CONSUMER = "assignment.safeguarding-revoked";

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

}

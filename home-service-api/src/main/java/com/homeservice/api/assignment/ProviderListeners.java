package com.homeservice.api.assignment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Assignment's reactions to the provider module's events (assignment.yaml, EVENTS). Each runs in the
 * event's market, in its own transaction, recorded with {@link ProcessedEvents}.
 * <p>
 * P1.C1a: an offboarded provider's search point is deleted (CANDIDATE SEARCH). The re-checks of
 * pending and accepted work (COMMITTED WORK WHEN THE PROVIDER OR THEIR TIME CHANGES) come with the
 * assignments, in P1.C1b.
 */
@Component
class ProviderListeners {

	static final String CONSUMER = "assignment.provider-status";

	private final ProcessedEvents processed;

	private final SearchPoints points;

	ProviderListeners(ProcessedEvents processed, SearchPoints points) {
		this.processed = processed;
		this.points = points;
	}

	@ApplicationModuleListener
	void on(ProviderStatusChanged event) {
		if (event.to() != ProviderStatus.OFFBOARDED) {
			return;
		}
		this.processed.processOnce(CONSUMER, event, () -> this.points.delete(event.providerId()));
	}

}

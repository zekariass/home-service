package com.homeservice.api.assignment;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderCategoryDeactivated;
import com.homeservice.api.provider.ProviderEligibilityChanged;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Assignment's reactions to the provider module's events (assignment.yaml, EVENTS; COMMITTED WORK
 * WHEN THE PROVIDER OR THEIR TIME CHANGES). Each runs in the event's market, entered before its own
 * transaction, and is recorded with {@link ProcessedEvents}.
 * <p>
 * An offboarded provider's search point is deleted (CANDIDATE SEARCH). Every event that can change
 * whether a provider may hold work, {@link ProviderEligibilityChanged} (published by vetting, by
 * suspension and by certification levels), {@link ProviderStatusChanged} and
 * {@link ProviderCategoryDeactivated}, re-checks the provider's work as it is now
 * ({@link AssignmentReactions#providerChanged}); the event says only which provider, so repeated,
 * late or out-of-order events lead to the same state.
 */
@Component
class ProviderListeners {

	static final String CONSUMER = "assignment.provider-status";

	static final String RECHECK_CONSUMER = "assignment.provider-recheck";

	private final ProcessedEvents processed;

	private final SearchPoints points;

	private final AssignmentReactions reactions;

	ProviderListeners(ProcessedEvents processed, SearchPoints points, AssignmentReactions reactions) {
		this.processed = processed;
		this.points = points;
		this.reactions = reactions;
	}

	@ApplicationModuleListener
	void on(ProviderStatusChanged event) {
		if (event.to() != ProviderStatus.OFFBOARDED) {
			return;
		}
		this.processed.processOnce(CONSUMER, event, () -> this.points.delete(event.providerId()));
	}

	@ApplicationModuleListener
	void recheck(ProviderStatusChanged event) {
		this.processed.processOnce(RECHECK_CONSUMER, event, () -> this.reactions.providerChanged(event.providerId()));
	}

	@ApplicationModuleListener
	void recheck(ProviderEligibilityChanged event) {
		this.processed.processOnce(RECHECK_CONSUMER, event, () -> this.reactions.providerChanged(event.providerId()));
	}

	@ApplicationModuleListener
	void recheck(ProviderCategoryDeactivated event) {
		this.processed.processOnce(RECHECK_CONSUMER, event, () -> this.reactions.providerChanged(event.providerId()));
	}

}

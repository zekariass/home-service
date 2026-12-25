package com.homeservice.api.provider;

import java.util.List;
import java.util.UUID;

/**
 * An ACTIVE provider's availability for a time window, for assignment (P1.C1): IDs and instants
 * only, no personal data.
 * @param windows the times within the window the provider is willing to work (weekly pattern and
 * exceptions, minus approved leave), clipped to the window, in time order; empty when none
 * @param onLeave approved leave covers at least one local day the window touches (assignment's
 * ON_LEAVE blocker)
 * @param coversWindow one window covers the whole time asked for (OUTSIDE_AVAILABILITY otherwise)
 */
public record ProviderAvailabilityMatch(UUID providerId, List<AvailabilityWindow> windows, boolean onLeave,
		boolean coversWindow) {

	public ProviderAvailabilityMatch {
		windows = List.copyOf(windows);
	}

}

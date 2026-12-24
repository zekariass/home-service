package com.homeservice.api.scheduling.agreement;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A generation run changed an agreement's occurrences: when the agreement was created, when the
 * rolling horizon moved on, or when a scope change took effect. Published only when something
 * changed.
 *
 * @param created occurrences generated for new slots
 * @param retimed unlocked occurrences whose times changed with the plan
 * @param cancelled unlocked occurrences the plan no longer has (each also has an
 * {@link OccurrenceStatusChanged})
 * @param keptLocked locked occurrences the plan no longer has, or would time differently, left
 * as they are: operations follow them up
 */
public record OccurrencesGenerated(UUID eventId, UUID marketId, UUID agreementId, List<UUID> created,
		List<UUID> retimed, List<UUID> cancelled, List<UUID> keptLocked) implements MarketEvent {

	public OccurrencesGenerated {
		created = List.copyOf(created);
		retimed = List.copyOf(retimed);
		cancelled = List.copyOf(cancelled);
		keptLocked = List.copyOf(keptLocked);
	}

}

package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Something made an agreement's occurrences match the agreement again: a generation run (when the
 * agreement was created, when the rolling horizon moved on, when a scope change or a pause took
 * effect), or the agreement completing or being cancelled. Published only when something changed
 * or needs a person's attention.
 *
 * @param created occurrences generated for new slots
 * @param retimed unlocked occurrences whose times changed with the plan
 * @param cancelled unlocked occurrences the plan no longer has, or that a pause skipped (each also
 * has an {@link OccurrenceStatusChanged})
 * @param keptLocked open occurrences the plan no longer has, or would time differently, that were
 * left as they are because they are locked (any open status but scheduled, a lock reason, or
 * inside the lock window); and, when a scope change or a pause applies, the open rescheduled
 * visits, which plan changes never touch. Operations follow them up. Every run that still finds
 * them reports them again (a holiday entered later can make a new one), so a consumer handles
 * them by occurrence ID.
 * @param dropped the start instants of holiday slots that {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY}
 * found no free day for, reported once, by the run that first plans them: the visit does not
 * happen
 */
public record OccurrencesGenerated(UUID eventId, UUID marketId, UUID agreementId, List<UUID> created,
		List<UUID> retimed, List<UUID> cancelled, List<UUID> keptLocked, List<Instant> dropped) implements MarketEvent {

	public OccurrencesGenerated {
		created = List.copyOf(created);
		retimed = List.copyOf(retimed);
		cancelled = List.copyOf(cancelled);
		keptLocked = List.copyOf(keptLocked);
		dropped = List.copyOf(dropped);
	}

}

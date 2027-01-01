package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Something made an agreement's occurrences match the agreement again: a generation run (when the
 * agreement was created, when the rolling horizon moved on, when a scope change or a pause took
 * effect), a recurring plan's unpaid hold ({@link AgreementService#setUnpaidHold}), or the agreement
 * completing or being cancelled. Published only when something changed
 * or needs a person's attention.
 *
 * @param created occurrences generated for new slots
 * @param retimed unlocked occurrences whose times changed with the plan
 * @param cancelled unlocked occurrences the plan no longer has, that a pause or an unpaid hold
 * skipped, or whose new
 * start an occurrence that stays already holds (each also has an {@link OccurrenceStatusChanged});
 * completing or cancelling the agreement cancels its future occurrences without a lock reason
 * @param keptLocked open occurrences left as they are that operations follow up: ones the plan no
 * longer has or would time differently, kept because they are locked (any open status but
 * scheduled, a lock reason, or inside the lock window); ones holding the start of a slot that
 * therefore was not generated (see {@code dropped}); and, when a scope change or a pause applies,
 * a plan's rescheduled visits it touches (the slot they were rescheduled from changed or went,
 * or their day is paused), which plan changes never move; and the visits an unpaid hold covers but
 * leaves as they are (provider confirmed, locked, or inside the lock window). A locked occurrence is reported again
 * by every run that still finds it so (a holiday entered later can make a new one), so a consumer
 * handles them by occurrence ID.
 * @param dropped the start instants of slots whose visit does not happen: holiday slots that
 * {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY} found no free day for, and slots whose start an
 * occurrence that stays already holds. A rolling run reports a slot only when it first plans it;
 * a run applying a scope change or a pause reports every such slot it still plans (not only the
 * new ones), and a slot a run gives up (its unlocked occurrence cancelled) is always reported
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

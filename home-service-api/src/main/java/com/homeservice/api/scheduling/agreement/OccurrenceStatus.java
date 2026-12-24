package com.homeservice.api.scheduling.agreement;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Where an occurrence (a visit or a placement shift) is in its own lifecycle (Design §8.5).
 * <p>
 * This module's transition table moves occurrences between {@link #SCHEDULED} or
 * {@link #PROVIDER_CONFIRMED} and {@link #SKIPPED}, {@link #RESCHEDULED} and {@link #CANCELLED}.
 * The visit-day states (provider confirmed, en route, arrived, in progress, completed, missed, no
 * access) are reached through rows that provider assignment (P1.C1) and fulfilment (P1.E1) add to
 * the same table.
 */
public enum OccurrenceStatus {

	SCHEDULED, PROVIDER_CONFIRMED, EN_ROUTE, ARRIVED, IN_PROGRESS, COMPLETED,

	/** The provider did not come (no-show). */
	MISSED,

	/** The provider could not get in (the customer's side). */
	NO_ACCESS,

	SKIPPED,

	/** Replaced by a new, linked occurrence. */
	RESCHEDULED,

	CANCELLED;

	private static final Set<OccurrenceStatus> OPEN = EnumSet.of(SCHEDULED, PROVIDER_CONFIRMED, EN_ROUTE, ARRIVED,
			IN_PROGRESS);

	/** The open statuses (see {@link #isOpen()}). */
	public static Set<OccurrenceStatus> openStatuses() {
		return Collections.unmodifiableSet(OPEN);
	}

	/** Whether the occurrence may still happen or is happening: not finished, skipped or replaced. */
	public boolean isOpen() {
		return OPEN.contains(this);
	}

}

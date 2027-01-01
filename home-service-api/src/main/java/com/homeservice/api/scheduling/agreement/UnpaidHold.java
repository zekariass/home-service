package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.persistence.OccurrenceEntity;

/**
 * Which visits an unpaid hold covers (Design §6.3; Plan P1.R1): those whose local date, in the
 * service location's time zone, is on or after the hold's first date. The date is the visit's
 * local date, never its UTC date, so a visit just after midnight local time belongs to the day it
 * happens on, also across a daylight-saving change; and which of them the hold skips. Pure
 * functions, no state.
 */
final class UnpaidHold {

	private UnpaidHold() {
	}

	/**
	 * Whether a visit starting at {@code startsAt} is on hold.
	 * @param from the first local date on hold, or {@code null} when nothing is
	 * @param zone the service location's time zone
	 */
	static boolean covers(@Nullable LocalDate from, Instant startsAt, ZoneId zone) {
		return from != null && !startsAt.atZone(zone).toLocalDate().isBefore(from);
	}

	/**
	 * Whether the hold skips a visit it covers: it is still scheduled (no provider has confirmed
	 * it), its only lock, if any, is its invoice's (the unpaid invoice is the reason for the hold),
	 * and it starts after the lock window. Any other covered visit goes ahead and is reported, as a
	 * pause leaves a locked visit.
	 */
	static boolean holds(OccurrenceEntity occurrence, Instant now, Duration lockWindow) {
		return occurrence.getStatus() == OccurrenceStatus.SCHEDULED
				&& Set.of(LockReason.INVOICED).containsAll(occurrence.getLocks())
				&& occurrence.getStartsAt().isAfter(now.plus(lockWindow));
	}

}

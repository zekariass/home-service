package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.jspecify.annotations.Nullable;

/**
 * Which visits an unpaid hold covers (Design §6.3; Plan P1.R1): those whose local date, in the
 * service location's time zone, is on or after the hold's first date. The date is the visit's
 * local date, never its UTC date, so a visit just after midnight local time belongs to the day it
 * happens on, also across a daylight-saving change. Pure function, no state.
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

}

package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * When an offer's response window opens and closes (assignment.yaml JOB OFFERS; Q6): it opens now,
 * or at the end of the quiet hours when the offer is made inside them, and closes after the
 * response window or at the cut-off before the visit's start, whichever is first. The quiet hours
 * are local times in the visit's time zone.
 * <p>
 * OPEN-QUESTION (assignment.yaml Q6; https://github.com/zekariass/home-service/pull/50): the
 * window, the cut-off and the quiet hours are ILLUSTRATIVE configuration values
 * ({@code home-service.assignment.markets.*.offers}) until the owner sets them.
 * @param quiet whether the offer is made inside the quiet hours (OFFERED rather than AWAITING_RESPONSE)
 */
record OfferTiming(boolean quiet, Instant windowOpensAt, Instant respondBy) {

	static OfferTiming at(Instant now, Instant startsAt, ZoneId zone, AssignmentProperties.Offers offers) {
		ZonedDateTime local = now.atZone(zone);
		boolean quiet = offers.quiet(local.toLocalTime());
		Instant opens = quiet ? quietHoursEnd(local, offers.quietHoursEnd()) : now;
		Instant closes = opens.plus(offers.responseWindow());
		Instant cutoff = startsAt.minus(offers.responseCutoffBeforeStart());
		return new OfferTiming(quiet, opens, closes.isBefore(cutoff) ? closes : cutoff);
	}

	/** Whether the window ends after it opens: otherwise it is too late to offer. */
	boolean usable() {
		return this.respondBy.isAfter(this.windowOpensAt);
	}

	/** The next end of the quiet hours after a local time inside them. */
	private static Instant quietHoursEnd(ZonedDateTime local, LocalTime end) {
		ZonedDateTime today = local.with(end);
		return (today.isAfter(local) ? today : local.plusDays(1).with(end)).toInstant();
	}

}

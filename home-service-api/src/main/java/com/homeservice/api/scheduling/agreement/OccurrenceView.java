package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An occurrence: a visit, or a placement shift (Design §4.3).
 *
 * @param id the occurrence's ID
 * @param agreementId its agreement
 * @param scheduleId the schedule version it belongs to
 * @param status where it is in its lifecycle
 * @param slot the schedule slot it was generated for, local to {@code timeZone}; {@code null} for
 * an occurrence made by a reschedule, or one a plan change removed
 * @param startsAt when it starts
 * @param endsAt when it ends, including approved extensions
 * @param timeZone the IANA time zone of the service location
 * @param onPublicHoliday whether its local date is one of the market's public holidays
 * @param extension the approved extensions so far
 * @param locks why it is locked against plan regeneration, besides the lock window
 * @param lockedNow whether a plan change would leave it alone now: a lock, a start within the
 * lock window, or a status other than scheduled
 * @param replacesOccurrenceId the occurrence a reschedule replaced with this one, if any
 * @param heldUnpaid whether a recurring plan's unpaid hold skipped it and has not restored it
 * ({@link AgreementService#setUnpaidHold})
 * @param heldUnpaidAt when the hold skipped it, while {@code heldUnpaid}; {@code null} otherwise.
 * Billing compares it with an invoice's issue time: a cycle invoice issued before the visit was
 * held charged it; one issued later (a catch-up on release) did not.
 */
public record OccurrenceView(UUID id, UUID agreementId, UUID scheduleId, OccurrenceStatus status,
		@Nullable LocalDateTime slot, Instant startsAt, Instant endsAt, ZoneId timeZone, boolean onPublicHoliday,
		Duration extension, Set<LockReason> locks, boolean lockedNow, @Nullable UUID replacesOccurrenceId,
		boolean heldUnpaid, @Nullable Instant heldUnpaidAt) {

	public OccurrenceView {
		locks = Set.copyOf(locks);
	}

	/** The start in the service location's time zone. */
	public ZonedDateTime localStart() {
		return this.startsAt.atZone(this.timeZone);
	}

}

package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider's reserved time, day by day (assignment.yaml AdminProviderWorkSchedule): every active
 * hold and commitment, named by IDs and codes only, never a customer.
 *
 * @param timeZone the provider's time zone, the zone of the local dates
 * @param to the last local date, inclusive
 */
public record WorkScheduleView(UUID providerId, ZoneId timeZone, LocalDate from, LocalDate to, List<Day> days) {

	public WorkScheduleView {
		days = List.copyOf(days);
	}

	/**
	 * One local day.
	 * @param assignedMinutes minutes of holds and commitments that day, without buffers
	 * @param maxAssignedMinutes the market's {@code maxAssignedMinutesPerDay} (Q5, illustrative)
	 */
	public record Day(LocalDate date, int assignedMinutes, int maxAssignedMinutes, List<Block> blocks) {

		public Day {
			blocks = List.copyOf(blocks);
		}

	}

	/**
	 * One hold or commitment that touches the day.
	 * @param holdId for a HOLD
	 * @param holdOwnerType for a HOLD: what holds the time
	 * @param holdOwnerId for a HOLD: the offer or assignment ID
	 * @param expiresAt for a HOLD
	 */
	public record Block(TimeBlockKind kind, Instant startsAt, Instant endsAt, Instant blockedUntil,
			@Nullable UUID holdId, @Nullable ProviderHoldOwnerType holdOwnerType, @Nullable UUID holdOwnerId,
			@Nullable Instant expiresAt) {

	}

}

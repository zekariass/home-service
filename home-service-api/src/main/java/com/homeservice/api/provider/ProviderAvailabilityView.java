package com.homeservice.api.provider;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider's availability (provider.yaml AdminProviderAvailability): the weekly pattern and the
 * exceptions from today on, as wall-clock times and local dates in {@code timeZone}, the IANA zone
 * of the provider's city. Approved leave is in the leave requests; the calendar combines them.
 * @param updatedAt when the pattern or an exception last changed (the record's creation while
 * nothing was set)
 * @param updatedBy who changed it last; absent while nothing was set
 * @param lockVersion the availability's own optimistic-lock version, 0 while nothing was set
 */
public record ProviderAvailabilityView(UUID providerId, ZoneId timeZone, List<WeeklySlot> weeklyPattern,
		List<ExceptionView> exceptions, Instant updatedAt, @Nullable ProviderActor updatedBy, long lockVersion) {

	public ProviderAvailabilityView {
		weeklyPattern = List.copyOf(weeklyPattern);
		exceptions = List.copyOf(exceptions);
	}

	/** DAY_OFF: not available that day. CHANGED_HOURS: available exactly in the exception's slots. */
	public enum ExceptionKind {

		DAY_OFF, CHANGED_HOURS

	}

	/** A time range on one local day, {@code startTime} before {@code endTime}; never across midnight. */
	public record TimeSlot(LocalTime startTime, LocalTime endTime) {

		public TimeSlot {
			Objects.requireNonNull(startTime, "startTime");
			Objects.requireNonNull(endTime, "endTime");
			if (!startTime.isBefore(endTime)) {
				throw new IllegalArgumentException("A slot starts before it ends");
			}
		}

		boolean overlaps(TimeSlot other) {
			return this.startTime.isBefore(other.endTime) && other.startTime.isBefore(this.endTime);
		}

	}

	/** A time range on a weekday, every week. */
	public record WeeklySlot(DayOfWeek day, LocalTime startTime, LocalTime endTime) {

		public WeeklySlot {
			Objects.requireNonNull(day, "day");
			new TimeSlot(startTime, endTime);
		}

		public TimeSlot slot() {
			return new TimeSlot(this.startTime, this.endTime);
		}

	}

	/** One day that differs from the weekly pattern; {@code slots} only for CHANGED_HOURS. */
	public record ExceptionView(UUID id, LocalDate date, ExceptionKind kind, List<TimeSlot> slots,
			ProviderActor createdBy, Instant createdAt) {

		public ExceptionView {
			slots = List.copyOf(slots);
		}

	}

}

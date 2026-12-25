package com.homeservice.api.provider;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.provider.AvailabilityCalendarView.Day;
import com.homeservice.api.provider.AvailabilityCalendarView.DaySource;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;

/**
 * Expands a provider's availability, wall-clock times and local dates in their time zone, into
 * concrete windows (instants) for a range of days. Pure: no clock, no database.
 * <p>
 * <b>Precedence</b> (provider.yaml AvailabilityDaySource): approved leave wins over everything and
 * leaves the day empty; then a DAY_OFF exception (empty); then a CHANGED_HOURS exception (its
 * slots instead of the pattern); otherwise the weekly pattern of the weekday.
 * <p>
 * <b>Time zones and DST.</b> A slot of a local date stands for exactly the instants whose local
 * date is that date and whose local time is in {@code [startTime, endTime)}. The day is cut at the
 * zone's offset transitions, and each piece maps local times to instants with its own offset, so:
 * <ul>
 * <li>a gap (clocks go forward) removes the local times that do not exist that day: 01:00 to
 * 04:00 across a 02:00 to 03:00 gap is two real hours;</li>
 * <li>an overlap (clocks go back) keeps both occurrences of the repeated local times: 00:00 to
 * 04:00 across a repeated 01:00 to 02:00 is five real hours, and a slot entirely inside the
 * repeated hour is two windows, an hour apart;</li>
 * <li>a day whose midnight does not exist starts at its first valid local time.</li>
 * </ul>
 * Zones without transitions (Africa/Addis_Ababa, Africa/Kampala) map each slot to one window.
 * Windows that touch or overlap are merged.
 */
final class AvailabilityExpansion {

	private AvailabilityExpansion() {
	}

	/** A CHANGED_HOURS or DAY_OFF exception of one date. */
	record ExceptionDay(ExceptionKind kind, List<TimeSlot> slots) {

		ExceptionDay {
			slots = List.copyOf(slots);
		}

	}

	/** Approved leave, {@code startsOn} to {@code endsOn} inclusive. */
	record LeaveSpan(LocalDate startsOn, LocalDate endsOn) {

		boolean covers(LocalDate date) {
			return !date.isBefore(this.startsOn) && !date.isAfter(this.endsOn);
		}

	}

	/** One provider's availability inputs, already restricted to the dates being expanded where that matters. */
	record Inputs(ZoneId zone, Map<DayOfWeek, List<TimeSlot>> pattern, Map<LocalDate, ExceptionDay> exceptions,
			List<LeaveSpan> leave) {

		Inputs {
			Objects.requireNonNull(zone, "zone");
			pattern = Map.copyOf(pattern);
			exceptions = Map.copyOf(exceptions);
			leave = List.copyOf(leave);
		}

		boolean onLeave(LocalDate date) {
			return this.leave.stream().anyMatch(span -> span.covers(date));
		}

	}

	/** The windows of the slots on one local date, merged and in time order. */
	static List<AvailabilityWindow> windows(LocalDate date, List<TimeSlot> slots, ZoneId zone) {
		if (slots.isEmpty()) {
			return List.of();
		}
		ZoneRules rules = zone.getRules();
		Instant dayStart = date.atStartOfDay(zone).toInstant();
		Instant dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();
		List<Instant> cuts = new ArrayList<>();
		cuts.add(dayStart);
		ZoneOffsetTransition transition = rules.nextTransition(dayStart);
		while (transition != null && transition.getInstant().isBefore(dayEnd)) {
			cuts.add(transition.getInstant());
			transition = rules.nextTransition(transition.getInstant());
		}
		cuts.add(dayEnd);
		List<AvailabilityWindow> windows = new ArrayList<>();
		for (int i = 0; i + 1 < cuts.size(); i++) {
			Instant pieceStart = cuts.get(i);
			Instant pieceEnd = cuts.get(i + 1);
			ZoneOffset offset = rules.getOffset(pieceStart);
			LocalDateTime localStart = LocalDateTime.ofInstant(pieceStart, offset);
			LocalDateTime localEnd = LocalDateTime.ofInstant(pieceEnd, offset);
			for (TimeSlot slot : slots) {
				LocalDateTime from = latest(date.atTime(slot.startTime()), localStart);
				LocalDateTime to = earliest(date.atTime(slot.endTime()), localEnd);
				if (from.isBefore(to)) {
					windows.add(new AvailabilityWindow(from.toInstant(offset), to.toInstant(offset)));
				}
			}
		}
		return merge(windows);
	}

	/** The calendar day of one local date. */
	static Day day(LocalDate date, Inputs inputs) {
		if (inputs.onLeave(date)) {
			return new Day(date, DaySource.LEAVE, List.of());
		}
		ExceptionDay exception = inputs.exceptions().get(date);
		if (exception != null) {
			return (exception.kind() == ExceptionKind.DAY_OFF) ? new Day(date, DaySource.DAY_OFF, List.of())
					: new Day(date, DaySource.CHANGED_HOURS, windows(date, exception.slots(), inputs.zone()));
		}
		return new Day(date, DaySource.WEEKLY_PATTERN,
				windows(date, inputs.pattern().getOrDefault(date.getDayOfWeek(), List.of()), inputs.zone()));
	}

	/** The calendar days from {@code from} to {@code to}, inclusive. */
	static List<Day> days(LocalDate from, LocalDate to, Inputs inputs) {
		List<Day> days = new ArrayList<>();
		for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
			days.add(day(date, inputs));
		}
		return days;
	}

	/** The local dates in the provider's zone that the instants {@code [from, to)} touch. */
	static List<LocalDate> datesTouched(Instant from, Instant to, ZoneId zone) {
		LocalDate first = LocalDate.ofInstant(from, zone);
		LocalDate last = LocalDate.ofInstant(to.minusNanos(1), zone);
		List<LocalDate> dates = new ArrayList<>();
		for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
			dates.add(date);
		}
		return dates;
	}

	/**
	 * The provider's availability within {@code [from, to)}: the windows of every local date it
	 * touches, clipped to it; whether approved leave covers any of those dates; and whether one
	 * window covers it all.
	 */
	static ProviderAvailabilityMatch match(UUID providerId, Instant from, Instant to, Inputs inputs) {
		List<AvailabilityWindow> clipped = new ArrayList<>();
		boolean onLeave = false;
		for (LocalDate date : datesTouched(from, to, inputs.zone())) {
			onLeave |= inputs.onLeave(date);
			for (AvailabilityWindow window : day(date, inputs).windows()) {
				Instant start = window.startsAt().isBefore(from) ? from : window.startsAt();
				Instant end = window.endsAt().isAfter(to) ? to : window.endsAt();
				if (start.isBefore(end)) {
					clipped.add(new AvailabilityWindow(start, end));
				}
			}
		}
		List<AvailabilityWindow> merged = merge(clipped);
		boolean covers = merged.stream().anyMatch(window -> window.covers(from, to));
		return new ProviderAvailabilityMatch(providerId, merged, onLeave, covers);
	}

	static List<AvailabilityWindow> merge(List<AvailabilityWindow> windows) {
		List<AvailabilityWindow> sorted = new ArrayList<>(windows);
		sorted.sort(Comparator.comparing(AvailabilityWindow::startsAt).thenComparing(AvailabilityWindow::endsAt));
		List<AvailabilityWindow> merged = new ArrayList<>();
		for (AvailabilityWindow window : sorted) {
			if (!merged.isEmpty() && !window.startsAt().isAfter(merged.getLast().endsAt())) {
				AvailabilityWindow last = merged.removeLast();
				merged.add(new AvailabilityWindow(last.startsAt(),
						window.endsAt().isAfter(last.endsAt()) ? window.endsAt() : last.endsAt()));
			}
			else {
				merged.add(window);
			}
		}
		return List.copyOf(merged);
	}

	/** The total length of the windows. */
	static Duration length(List<AvailabilityWindow> windows) {
		return windows.stream()
			.map(window -> Duration.between(window.startsAt(), window.endsAt()))
			.reduce(Duration.ZERO, Duration::plus);
	}

	private static LocalDateTime latest(LocalDateTime a, LocalDateTime b) {
		return a.isAfter(b) ? a : b;
	}

	private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
		return a.isBefore(b) ? a : b;
	}

}

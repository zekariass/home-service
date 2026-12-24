package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

/**
 * Works out the occurrences a schedule wants in a window: a pure function of the schedule
 * versions, the zone, the window, the holidays, the holiday rule and the pauses. It reads no
 * clock and does no I/O, so it is tested on its own ({@code OccurrencePlannerTests}).
 * <p>
 * <b>Slots.</b> A slot is a local date at the rule's local start time. It belongs to the window,
 * and to a schedule version, by the instant it starts at in the zone: {@code from} inclusive,
 * {@code until} exclusive, a version from its {@code effectiveFrom} until its
 * {@code effectiveUntil}. A one-time rule's slot ignores {@code until}, so a one-time order far
 * ahead still gets its one occurrence. Local times become instants with
 * {@link ZonedDateTime#of(LocalDateTime, ZoneId)}: in a daylight-saving gap the start moves forward
 * by the gap, in an overlap it takes the earlier offset. The end is the start plus the duration,
 * in elapsed time.
 * <p>
 * <b>Holidays and pauses</b> apply to weekly rules only (a one-time order's date was chosen; its
 * occurrence is only marked when it is a holiday). A slot whose date is paused is left out. A slot
 * on a public holiday follows the {@link HolidayRule}.
 */
final class OccurrencePlanner {

	/** How far {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY} looks ahead. */
	static final int MAX_MOVE_DAYS = 6;

	private OccurrencePlanner() {
	}

	/**
	 * One schedule version and when it is in effect.
	 *
	 * @param effectiveUntil exclusive, or {@code null} for the latest version
	 */
	record Span(UUID scheduleId, ScheduleRule rule, Instant effectiveFrom, @Nullable Instant effectiveUntil) {

		Span {
			Objects.requireNonNull(scheduleId, "scheduleId");
			Objects.requireNonNull(rule, "rule");
			Objects.requireNonNull(effectiveFrom, "effectiveFrom");
		}

		boolean covers(Instant slotStart) {
			return !slotStart.isBefore(this.effectiveFrom)
					&& (this.effectiveUntil == null || slotStart.isBefore(this.effectiveUntil));
		}

	}

	/** Local dates with no occurrences, both inclusive. */
	record Pause(LocalDate startsOn, LocalDate endsOn) {

		boolean covers(LocalDate date) {
			return !date.isBefore(this.startsOn) && !date.isAfter(this.endsOn);
		}

	}

	/**
	 * An occurrence the schedule wants.
	 *
	 * @param slot the slot, the occurrence's identity within the agreement
	 * @param startsAt when it starts: the slot's start, or a later day's if moved off a holiday
	 */
	record Planned(UUID scheduleId, LocalDateTime slot, Instant startsAt, Instant endsAt, boolean onPublicHoliday) {

	}

	/** The occurrences wanted in [{@code from}, {@code until}), by start. */
	static List<Planned> plan(List<Span> spans, ZoneId zone, Instant from, Instant until,
			Predicate<LocalDate> isHoliday, HolidayRule holidayRule, List<Pause> pauses) {
		List<Planned> planned = new ArrayList<>();
		for (Span span : spans) {
			switch (span.rule()) {
				case ScheduleRule.OneTime oneTime -> planOneTime(span, oneTime, zone, from, isHoliday, planned);
				case ScheduleRule.Weekly weekly -> planWeekly(span, weekly, zone, from, until, isHoliday, holidayRule,
						pauses, planned);
			}
		}
		planned.sort(Comparator.comparing(Planned::startsAt).thenComparing(Planned::slot));
		return List.copyOf(planned);
	}

	/** The instant a local date and time starts at in the zone. */
	static Instant at(LocalDateTime local, ZoneId zone) {
		return ZonedDateTime.of(local, zone).toInstant();
	}

	/** The instant a local date starts at in the zone (its first moment, which DST can move). */
	static Instant startOf(LocalDate date, ZoneId zone) {
		return date.atStartOfDay(zone).toInstant();
	}

	/**
	 * Whether the latest version can still have slots starting at or after {@code after}: an
	 * open-ended weekly rule always can, a bounded one until its last slot (moved up to
	 * {@link #MAX_MOVE_DAYS} later under {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY}), a one-time
	 * rule never (its only slot is planned at once).
	 */
	static boolean hasSlotsAfter(List<Span> spans, ZoneId zone, Instant after, HolidayRule holidayRule) {
		int slack = (holidayRule == HolidayRule.MOVE_TO_NEXT_FREE_DAY) ? MAX_MOVE_DAYS : 0;
		return spans.stream().filter(span -> span.effectiveUntil() == null).anyMatch(span -> switch (span.rule()) {
			case ScheduleRule.OneTime oneTime -> false;
			case ScheduleRule.Weekly weekly -> {
				LocalDate endsOn = weekly.endsOn();
				if (endsOn == null) {
					yield true;
				}
				LocalDate last = endsOn;
				while (!last.isBefore(weekly.startsOn()) && !weekly.occursOn(last)) {
					last = last.minusDays(1);
				}
				yield !last.isBefore(weekly.startsOn())
						&& !at(last.plusDays(slack).atTime(weekly.startTime()), zone).isBefore(after);
			}
		});
	}

	private static void planOneTime(Span span, ScheduleRule.OneTime rule, ZoneId zone, Instant from,
			Predicate<LocalDate> isHoliday, List<Planned> planned) {
		LocalDateTime slot = rule.date().atTime(rule.startTime());
		Instant start = at(slot, zone);
		if (!start.isBefore(from) && span.covers(start)) {
			planned.add(new Planned(span.scheduleId(), slot, start, start.plus(rule.duration()),
					isHoliday.test(rule.date())));
		}
	}

	private static void planWeekly(Span span, ScheduleRule.Weekly rule, ZoneId zone, Instant from, Instant until,
			Predicate<LocalDate> isHoliday, HolidayRule holidayRule, List<Pause> pauses, List<Planned> planned) {
		if (!until.isAfter(from)) {
			return;
		}
		LocalDate first = max(rule.startsOn(), from.atZone(zone).toLocalDate().minusDays(1));
		LocalDate last = until.atZone(zone).toLocalDate().plusDays(1);
		if (rule.endsOn() != null && rule.endsOn().isBefore(last)) {
			last = rule.endsOn();
		}
		for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
			if (!rule.occursOn(date)) {
				continue;
			}
			LocalDateTime slot = date.atTime(rule.startTime());
			Instant slotStart = at(slot, zone);
			if (slotStart.isBefore(from) || !slotStart.isBefore(until) || !span.covers(slotStart)
					|| paused(date, pauses)) {
				continue;
			}
			if (!isHoliday.test(date)) {
				planned.add(planned(span, rule, slot, date, zone, false));
				continue;
			}
			switch (holidayRule) {
				case KEEP -> planned.add(planned(span, rule, slot, date, zone, true));
				case SKIP -> {
				}
				case MOVE_TO_NEXT_FREE_DAY -> {
					LocalDate moved = nextFreeDay(rule, date, isHoliday, pauses);
					if (moved != null) {
						planned.add(planned(span, rule, slot, moved, zone, false));
					}
				}
			}
		}
	}

	private static @Nullable LocalDate nextFreeDay(ScheduleRule.Weekly rule, LocalDate holiday,
			Predicate<LocalDate> isHoliday, List<Pause> pauses) {
		for (int days = 1; days <= MAX_MOVE_DAYS; days++) {
			LocalDate candidate = holiday.plusDays(days);
			if (rule.endsOn() != null && candidate.isAfter(rule.endsOn())) {
				return null;
			}
			if (!isHoliday.test(candidate) && !rule.occursOn(candidate) && !paused(candidate, pauses)) {
				return candidate;
			}
		}
		return null;
	}

	private static Planned planned(Span span, ScheduleRule rule, LocalDateTime slot, LocalDate on, ZoneId zone,
			boolean onPublicHoliday) {
		Instant start = at(on.atTime(rule.startTime()), zone);
		return new Planned(span.scheduleId(), slot, start, start.plus(rule.duration()), onPublicHoliday);
	}

	private static boolean paused(LocalDate date, List<Pause> pauses) {
		return pauses.stream().anyMatch(pause -> pause.covers(date));
	}

	private static LocalDate max(LocalDate a, LocalDate b) {
		return a.isAfter(b) ? a : b;
	}

}

package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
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
 * <p>
 * <b>Moves.</b> Under {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY} the regular slots of every version
 * are planned first, then the holiday slots are moved in slot order, each to the first later day
 * (within the reach) that is not a holiday, not paused, not past its rule's end, has no slot of any
 * version, was not taken by an earlier move of the same run, and holds no occurrence the caller
 * keeps where it is. So no two visits of an agreement are moved onto the same day, nor onto a day
 * with a visit. A holiday slot with no free day is dropped and returned in {@link Plan#dropped()}.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 2): how far a
 * visit may move, onto which days (Sundays, outside business hours or the service window), and what
 * happens when no day is free (dropped now, and reported) are business rules the design leaves
 * open. The visit keeps its local start time, on any weekday.
 */
final class OccurrencePlanner {

	/** Takes no day: for a caller that keeps no occurrence out of the plan. */
	static final BiPredicate<LocalDate, LocalDateTime> NOTHING_TAKEN = (date, slot) -> false;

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

	/**
	 * What a schedule wants in a window.
	 *
	 * @param planned the occurrences wanted, by start
	 * @param dropped holiday slots that {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY} found no free day
	 * for, by slot
	 */
	record Plan(List<Planned> planned, List<LocalDateTime> dropped) {

		Plan {
			planned = List.copyOf(planned);
			dropped = List.copyOf(dropped);
		}

	}

	/**
	 * The occurrences wanted for slots in [{@code from}, {@code until}).
	 * @param moveDays how many days after a holiday a slot may move to
	 * @param takenByOther whether a local date holds an occurrence that stays where it is (a locked
	 * or rescheduled one), other than the one of the given slot
	 */
	static Plan plan(List<Span> spans, ZoneId zone, Instant from, Instant until, Predicate<LocalDate> isHoliday,
			HolidayRule holidayRule, List<Pause> pauses, int moveDays,
			BiPredicate<LocalDate, LocalDateTime> takenByOther) {
		List<Planned> planned = new ArrayList<>();
		List<Move> moves = new ArrayList<>();
		for (Span span : spans) {
			switch (span.rule()) {
				case ScheduleRule.OneTime oneTime -> planOneTime(span, oneTime, zone, from, isHoliday, planned);
				case ScheduleRule.Weekly weekly -> planWeekly(span, weekly, zone, from, until, isHoliday, holidayRule,
						pauses, planned, moves);
			}
		}
		moves.sort(Comparator.comparing(Move::slot));
		Set<LocalDate> movedTo = new HashSet<>();
		List<LocalDateTime> dropped = new ArrayList<>();
		for (Move move : moves) {
			LocalDate to = nextFreeDay(spans, zone, move, isHoliday, pauses, moveDays, movedTo, takenByOther);
			if (to == null) {
				dropped.add(move.slot());
			}
			else {
				movedTo.add(to);
				planned.add(planned(move.span(), move.rule(), move.slot(), to, zone, false));
			}
		}
		planned.sort(Comparator.comparing(Planned::startsAt).thenComparing(Planned::slot));
		return new Plan(planned, dropped);
	}

	/** A holiday slot to move. */
	private record Move(Span span, ScheduleRule.Weekly rule, LocalDateTime slot) {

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
	 * {@code moveDays} later under {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY}), a one-time rule never
	 * (its only slot is planned at once).
	 */
	static boolean hasSlotsAfter(List<Span> spans, ZoneId zone, Instant after, HolidayRule holidayRule,
			int moveDays) {
		int slack = (holidayRule == HolidayRule.MOVE_TO_NEXT_FREE_DAY) ? moveDays : 0;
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
			Predicate<LocalDate> isHoliday, HolidayRule holidayRule, List<Pause> pauses, List<Planned> planned,
			List<Move> moves) {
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
				case MOVE_TO_NEXT_FREE_DAY -> moves.add(new Move(span, rule, slot));
			}
		}
	}

	private static @Nullable LocalDate nextFreeDay(List<Span> spans, ZoneId zone, Move move,
			Predicate<LocalDate> isHoliday, List<Pause> pauses, int moveDays, Set<LocalDate> movedTo,
			BiPredicate<LocalDate, LocalDateTime> takenByOther) {
		LocalDate holiday = move.slot().toLocalDate();
		LocalDate endsOn = move.rule().endsOn();
		for (int days = 1; days <= moveDays; days++) {
			LocalDate candidate = holiday.plusDays(days);
			if (endsOn != null && candidate.isAfter(endsOn)) {
				return null;
			}
			if (!isHoliday.test(candidate) && !paused(candidate, pauses) && !movedTo.contains(candidate)
					&& !hasSlotOn(spans, zone, candidate) && !takenByOther.test(candidate, move.slot())) {
				return candidate;
			}
		}
		return null;
	}

	/** Whether any version has a slot on the date (holiday or not: a conservative choice). */
	private static boolean hasSlotOn(List<Span> spans, ZoneId zone, LocalDate date) {
		for (Span span : spans) {
			if (span.rule().occursOn(date) && span.covers(at(date.atTime(span.rule().startTime()), zone))) {
				return true;
			}
		}
		return false;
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

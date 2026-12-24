package com.homeservice.api.scheduling.agreement;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * An agreement's schedule rule: when its occurrences are (Design §4.3, §5.1). A small explicit
 * model rather than RFC 5545 recurrence rules, because the services need only these shapes:
 * a single visit, or the same weekdays at the same local time every week or every few weeks
 * ("Monday, Wednesday and Friday, half-day, for 4 weeks"; "Monday to Saturday, 8:00 to 17:00").
 * <p>
 * Dates and the start time are local to the agreement's service location; the duration is
 * elapsed time. The instants are worked out in the service location's time zone when occurrences
 * are generated, so a daylight-saving change keeps the local start time: a start time in a gap
 * moves forward by the gap's length, and one in an overlap takes the earlier offset (the rules of
 * {@link java.time.ZonedDateTime#of}).
 * <p>
 * Limits of the model, not business rules: a duration is a positive whole number of minutes and
 * at most 24 hours, and the start time is a whole minute.
 */
public sealed interface ScheduleRule permits ScheduleRule.OneTime, ScheduleRule.Weekly {

	/** The longest occurrence the model allows. */
	Duration MAX_DURATION = Duration.ofHours(24);

	/** The first date the rule can have a slot on. */
	LocalDate startsOn();

	/** The last date it can have a slot on, or {@code null} if it is open-ended. */
	@Nullable LocalDate endsOn();

	/** The local start time of every slot. */
	LocalTime startTime();

	/** How long each occurrence lasts (elapsed time). */
	Duration duration();

	/** Whether the rule has a slot on the local date. */
	boolean occursOn(LocalDate date);

	/**
	 * One occurrence: a one-time order's visit.
	 *
	 * @param date the local date
	 * @param startTime the local start time
	 * @param duration how long it lasts
	 */
	record OneTime(LocalDate date, LocalTime startTime, Duration duration) implements ScheduleRule {

		public OneTime {
			Objects.requireNonNull(date, "date");
			checkStartTime(startTime);
			checkDuration(duration);
		}

		@Override
		public LocalDate startsOn() {
			return this.date;
		}

		@Override
		public LocalDate endsOn() {
			return this.date;
		}

		@Override
		public boolean occursOn(LocalDate date) {
			return this.date.equals(date);
		}

	}

	/**
	 * The same weekdays at the same local time, every {@code intervalWeeks}-th week. Weeks start on
	 * Monday and are counted from the week of {@code startsOn}: with an interval of 2, the week of
	 * {@code startsOn} has slots, the next one does not, and so on.
	 *
	 * @param startsOn the first date a slot can be on
	 * @param endsOn the last date a slot can be on (inclusive), or {@code null} for no end (a
	 * placement until notice)
	 * @param days the weekdays with a slot, at least one
	 * @param startTime the local start time
	 * @param duration how long each occurrence lasts
	 * @param intervalWeeks 1 for every week, 2 for every other week, and so on
	 */
	record Weekly(LocalDate startsOn, @Nullable LocalDate endsOn, Set<DayOfWeek> days, LocalTime startTime,
			Duration duration, int intervalWeeks) implements ScheduleRule {

		public Weekly {
			Objects.requireNonNull(startsOn, "startsOn");
			if (endsOn != null && endsOn.isBefore(startsOn)) {
				throw new IllegalArgumentException("A schedule cannot end (" + endsOn + ") before it starts (" + startsOn + ")");
			}
			Objects.requireNonNull(days, "days");
			if (days.isEmpty()) {
				throw new IllegalArgumentException("A weekly schedule needs at least one weekday");
			}
			days = Collections.unmodifiableSet(EnumSet.copyOf(days));
			checkStartTime(startTime);
			checkDuration(duration);
			if (intervalWeeks < 1) {
				throw new IllegalArgumentException("The interval must be at least 1 week: " + intervalWeeks);
			}
		}

		@Override
		public boolean occursOn(LocalDate date) {
			if (date.isBefore(this.startsOn) || (this.endsOn != null && date.isAfter(this.endsOn))
					|| !this.days.contains(date.getDayOfWeek())) {
				return false;
			}
			long weeks = ChronoUnit.WEEKS.between(monday(this.startsOn), monday(date));
			return weeks % this.intervalWeeks == 0;
		}

		private static LocalDate monday(LocalDate date) {
			return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		}

	}

	private static void checkStartTime(LocalTime startTime) {
		Objects.requireNonNull(startTime, "startTime");
		if (startTime.getSecond() != 0 || startTime.getNano() != 0) {
			throw new IllegalArgumentException("The start time must be a whole minute: " + startTime);
		}
	}

	private static void checkDuration(Duration duration) {
		Objects.requireNonNull(duration, "duration");
		if (!duration.isPositive() || duration.compareTo(MAX_DURATION) > 0
				|| !duration.equals(Duration.ofMinutes(duration.toMinutes()))) {
			throw new IllegalArgumentException(
					"The duration must be a whole number of minutes, more than 0 and at most 24 hours: " + duration);
		}
	}

}

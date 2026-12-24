package com.homeservice.api.markets;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A market's business time: its weekly business hours and public holidays in its IANA time zone
 * (Design §8.3: "business hours and holidays follow the market's calendar"). SLA timers use it,
 * for example "offer sent within 2 business hours".
 * <p>
 * Business time runs only inside an opening interval on a day that is not a public holiday; a
 * holiday closes the whole local day. Local dates and times are turned into instants with the
 * zone's rules, so daylight-saving changes (none in Ethiopia or Uganda today) are handled.
 * <p>
 * The class is immutable and does no I/O: {@link BusinessCalendarService#calendar()} builds one for
 * the current market. It never reads the clock; pass the start instant, or use
 * {@link BusinessCalendarService#businessDeadline}, which takes "now" from the injected
 * {@code Clock}.
 */
public final class BusinessCalendar {

	/** How far ahead {@link #plus} searches for business time before giving up. */
	static final int MAX_DAYS_SEARCHED = 3 * 366;

	private final ZoneId zone;

	private final Map<DayOfWeek, List<Interval>> week = new EnumMap<>(DayOfWeek.class);

	private final Predicate<LocalDate> holiday;

	/**
	 * @param zone the market's IANA time zone
	 * @param hours the weekly opening intervals; overlapping or touching ones are merged
	 * @param holiday whether a local date is a public holiday
	 */
	public BusinessCalendar(ZoneId zone, Collection<BusinessHoursInterval> hours, Predicate<LocalDate> holiday) {
		this.zone = Objects.requireNonNull(zone, "zone");
		this.holiday = Objects.requireNonNull(holiday, "holiday");
		for (DayOfWeek day : DayOfWeek.values()) {
			week.put(day, merged(hours.stream().filter(interval -> interval.dayOfWeek() == day).toList()));
		}
	}

	public ZoneId zone() {
		return zone;
	}

	/** Whether the local date is a public holiday. */
	public boolean isHoliday(LocalDate date) {
		return holiday.test(date);
	}

	/** Whether business time is running at the instant. */
	public boolean isOpen(Instant instant) {
		ZonedDateTime local = instant.atZone(zone);
		LocalDate date = local.toLocalDate();
		return !isHoliday(date) && week.get(date.getDayOfWeek()).stream().anyMatch(interval -> {
			Instant opens = at(date, interval.opensAt());
			return !instant.isBefore(opens) && instant.isBefore(at(date, interval.closesAt()));
		});
	}

	/**
	 * The instant at which {@code amount} of business time has run after {@code start}. Time
	 * outside business hours does not count: "2 business hours from Friday 16:00", with hours
	 * Monday to Friday 08:00 to 17:00, is the next business day at 09:00. A deadline that exactly
	 * uses up an interval is that interval's closing time. A zero amount is {@code start} itself
	 * during business time, otherwise the next opening.
	 * @throws IllegalArgumentException if {@code amount} is negative
	 * @throws BusinessHoursNotConfiguredException if the market has no business hours, or there is
	 * not enough business time within {@value #MAX_DAYS_SEARCHED} days
	 */
	public Instant plus(Instant start, Duration amount) {
		if (amount.isNegative()) {
			throw new IllegalArgumentException("Business time to add cannot be negative: " + amount);
		}
		requireSomeBusinessHours();
		Duration remaining = amount;
		LocalDate date = start.atZone(zone).toLocalDate();
		for (int day = 0; day < MAX_DAYS_SEARCHED; day++, date = date.plusDays(1)) {
			if (isHoliday(date)) {
				continue;
			}
			for (Interval interval : week.get(date.getDayOfWeek())) {
				Instant opens = max(at(date, interval.opensAt()), start);
				Instant closes = at(date, interval.closesAt());
				if (!opens.isBefore(closes)) {
					continue;
				}
				Duration available = Duration.between(opens, closes);
				if (remaining.compareTo(available) <= 0) {
					return opens.plus(remaining);
				}
				remaining = remaining.minus(available);
			}
		}
		throw new BusinessHoursNotConfiguredException(
				"Not enough business time within " + MAX_DAYS_SEARCHED + " days of " + start);
	}

	/**
	 * The business time between two instants, for example how long an SLA timer has run. Zero when
	 * {@code to} is not after {@code from} (a timer that has not started yet has run for no time).
	 * A market without business hours has zero business time between any two instants.
	 */
	public Duration between(Instant from, Instant to) {
		if (!to.isAfter(from)) {
			return Duration.ZERO;
		}
		Duration total = Duration.ZERO;
		LocalDate last = to.atZone(zone).toLocalDate();
		for (LocalDate date = from.atZone(zone).toLocalDate(); !date.isAfter(last); date = date.plusDays(1)) {
			if (isHoliday(date)) {
				continue;
			}
			for (Interval interval : week.get(date.getDayOfWeek())) {
				Instant opens = max(at(date, interval.opensAt()), from);
				Instant closes = min(at(date, interval.closesAt()), to);
				if (opens.isBefore(closes)) {
					total = total.plus(Duration.between(opens, closes));
				}
			}
		}
		return total;
	}

	private void requireSomeBusinessHours() {
		if (week.values().stream().allMatch(List::isEmpty)) {
			throw new BusinessHoursNotConfiguredException("The market has no business hours configured");
		}
	}

	private Instant at(LocalDate date, LocalTime time) {
		return ZonedDateTime.of(date, time, zone).toInstant();
	}

	private static Instant max(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}

	private static List<Interval> merged(List<BusinessHoursInterval> intervals) {
		List<Interval> merged = new ArrayList<>();
		intervals.stream().sorted(Comparator.comparing(BusinessHoursInterval::opensAt)).forEach(next -> {
			Interval last = merged.isEmpty() ? null : merged.getLast();
			if (last != null && !next.opensAt().isAfter(last.closesAt())) {
				merged.set(merged.size() - 1, new Interval(last.opensAt(),
						next.closesAt().isAfter(last.closesAt()) ? next.closesAt() : last.closesAt()));
			}
			else {
				merged.add(new Interval(next.opensAt(), next.closesAt()));
			}
		});
		return List.copyOf(merged);
	}

	private record Interval(LocalTime opensAt, LocalTime closesAt) {
	}

}

package com.homeservice.api.billing;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * The arithmetic of billing schedules: periods, when each is invoiced, the visits a period
 * charges, and due dates. Pure functions, no state.
 * <p>
 * A recurring plan's cycle invoice charges every slot its schedule rule has in the cycle, at the
 * agreed price per visit, issued before the cycle starts (Design §6.3: reminders "before each
 * cycle's payment is due"; unpaid past the grace period, visits pause). It counts the rule's slots
 * rather than the generated occurrences because the cycle is invoiced before rolling generation
 * (Design §15.7) has reached its end. A slot on a public holiday is left out when the agreement
 * skips holidays, and counted on its own date when it keeps or moves them.
 */
final class BillingPeriods {

	private BillingPeriods() {
	}

	/**
	 * Period {@code number} of a schedule: local dates from {@code startsOn} (inclusive) to
	 * {@code endsOn} (exclusive). A single-invoice schedule has only period 0, the day of its
	 * one-time order.
	 */
	static Period period(BillingCadence cadence, LocalDate anchor, @Nullable Integer cycleDays, int number) {
		if (number < 0) {
			throw new IllegalArgumentException("A period number is at least 0");
		}
		return switch (cadence) {
			case SINGLE -> {
				if (number != 0) {
					throw new IllegalArgumentException("A single-invoice schedule has only period 0");
				}
				yield new Period(0, anchor, anchor.plusDays(1));
			}
			case CYCLE -> {
				long days = Objects.requireNonNull(cycleDays, "cycleDays");
				LocalDate starts = anchor.plusDays(days * number);
				yield new Period(number, starts, starts.plusDays(days));
			}
			case MONTH -> new Period(number, anchor.plusMonths(number), anchor.plusMonths(number + 1L));
		};
	}

	/** The instant a period starts: the start of its first day in the service location's zone. */
	static Instant startOf(Period period, ZoneId zone) {
		return period.startsOn().atStartOfDay(zone).toInstant();
	}

	/** The instant a period ends: the start of the first day after it, in the service location's zone. */
	static Instant endOf(Period period, ZoneId zone) {
		return period.endsOn().atStartOfDay(zone).toInstant();
	}

	/** When a period after the first is invoiced: {@code leadTime} before it starts. */
	static Instant issueAt(Period period, ZoneId zone, Duration leadTime) {
		return micros(startOf(period, zone).minus(leadTime));
	}

	/** Whether the period starts after the schedule rule's last date, so it has nothing to invoice. */
	static boolean afterSchedule(ScheduleRule rule, Period period) {
		LocalDate endsOn = rule.endsOn();
		return endsOn != null && period.startsOn().isAfter(endsOn);
	}

	/**
	 * The dates in the period on which the rule has a slot, in order, leaving out the ones in
	 * {@code skippedDates} (public holidays, for an agreement that skips them).
	 */
	static List<LocalDate> slotDates(ScheduleRule rule, Period period, Set<LocalDate> skippedDates) {
		List<LocalDate> dates = new ArrayList<>();
		LocalDate first = rule.startsOn().isAfter(period.startsOn()) ? rule.startsOn() : period.startsOn();
		LocalDate last = period.endsOn().minusDays(1);
		LocalDate ruleEnd = rule.endsOn();
		if (ruleEnd != null && ruleEnd.isBefore(last)) {
			last = ruleEnd;
		}
		for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
			if (rule.occursOn(date) && !skippedDates.contains(date)) {
				dates.add(date);
			}
		}
		return dates;
	}

	/** The instant a slot on {@code date} starts, by the rules of {@link ZonedDateTime#of}. */
	static Instant slotStart(LocalDate date, LocalTime startTime, ZoneId zone) {
		return ZonedDateTime.of(date, startTime, zone).toInstant();
	}

	/**
	 * When an invoice issued at {@code issuedAt} is due: {@code paymentTerms} after it is issued, or
	 * when the service it charges starts if that is sooner, but never before it is issued.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 2): due-date
	 * terms are not in the design. Built: payment before the service starts (Design §10.1: the
	 * customer pays, then the order is confirmed and delivered), within illustrative payment terms.
	 * @param serviceStart when the first visit or shift it charges starts; {@code null} for a charge
	 * with no service ahead (an additional invoice)
	 */
	static Instant dueAt(Instant issuedAt, @Nullable Instant serviceStart, Duration paymentTerms) {
		Instant due = issuedAt.plus(paymentTerms);
		if (serviceStart != null && serviceStart.isBefore(due)) {
			due = serviceStart.isAfter(issuedAt) ? serviceStart : issuedAt;
		}
		return micros(due);
	}

	/** An instant at the microsecond precision PostgreSQL stores. */
	static Instant micros(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS);
	}

	/**
	 * A period of a billing schedule.
	 * @param number from 0
	 * @param startsOn its first local date
	 * @param endsOn the first local date after it
	 */
	record Period(int number, LocalDate startsOn, LocalDate endsOn) {

		Period {
			if (!endsOn.isAfter(startsOn)) {
				throw new IllegalArgumentException("A period ends after it starts");
			}
		}

	}

}

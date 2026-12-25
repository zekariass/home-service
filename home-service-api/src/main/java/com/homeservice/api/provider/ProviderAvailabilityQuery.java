package com.homeservice.api.provider;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.AvailabilityExpansion.ExceptionDay;
import com.homeservice.api.provider.AvailabilityExpansion.Inputs;
import com.homeservice.api.provider.AvailabilityExpansion.LeaveSpan;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.persistence.AvailabilityQueries;
import com.homeservice.api.provider.persistence.AvailabilityQueries.ActiveProviderRow;
import com.homeservice.api.provider.persistence.AvailabilityQueries.ExceptionRow;
import com.homeservice.api.provider.persistence.AvailabilityQueries.LeaveRow;
import com.homeservice.api.provider.persistence.AvailabilityQueries.WeeklySlotRow;

/**
 * The availability query for assignment (P1.C1; assignment.yaml "Distance, availability and the
 * calendar"): which ACTIVE providers are willing to work in a time window, from the one
 * availability source (Design §8.6). It returns IDs and instants only, never personal data, and
 * leaves holds, commitments and travel buffers to assignment, which subtracts its own.
 * <p>
 * <b>Design: index-backed bulk reads plus an in-memory expansion over a bounded window.</b> Four
 * statements per call (per {@value AvailabilityQueries#MAX_IDS} IDs given), whatever the number
 * of providers: the ACTIVE providers (with their zone),
 * the weekly slots of the weekdays the window touches, the exceptions dated in it and the APPROVED
 * leave overlapping it, each restricted by an index on {@code market_id} and the weekday or date
 * (V20261225_1900), plus the market's coverage zones and cities once, for the zones of providers
 * without an availability row. The last three do not join {@code providers}; rows of providers
 * that are not ACTIVE are read and ignored. The window is at most {@link #MAX_WINDOW} long, so
 * the dates read are bounded (the window's UTC dates widened by a day on each side, which covers
 * every zone's local dates), and the expansion is linear in the rows read. A recurring weekly
 * pattern cannot be matched to a window in plain SQL across DST changes and per-provider zones
 * without expanding it anyway, so
 * the expansion happens once, in {@link AvailabilityExpansion}, with the same rules as the staff
 * calendar. For a launch city (a few thousand providers) that is a few thousand rows per call;
 * {@code ProviderAvailabilityQueryIntegrationTest} checks it on 2,000 seeded providers.
 * <p>
 * Market-scoped: works in the caller's market and binds {@code market_id} in every statement.
 * Only ACTIVE providers are returned: a SUSPENDED, applicant, offboarded or closed record is never
 * available, whatever its pattern; eligibility for a service is
 * {@link ProviderEligibilityService}'s.
 */
@Service
public class ProviderAvailabilityQuery {

	/** The longest window one call answers for. */
	public static final Duration MAX_WINDOW = Duration.ofDays(ProviderAvailabilityService.MAX_CALENDAR_DAYS);

	private final AvailabilityQueries queries;

	private final ProviderTimeZones zones;

	ProviderAvailabilityQuery(AvailabilityQueries queries, ProviderTimeZones zones) {
		this.queries = queries;
		this.zones = zones;
	}

	/**
	 * The availability of each of these providers that is ACTIVE within {@code [from, to)}, in the
	 * order of the IDs given; providers that are not ACTIVE, or not of this market, are left out.
	 * A provider who never set an availability has no windows.
	 * @throws IllegalArgumentException for an empty window, or one longer than {@link #MAX_WINDOW}
	 */
	@Transactional(readOnly = true)
	public List<ProviderAvailabilityMatch> availability(Collection<UUID> providerIds, Instant from, Instant to) {
		checkWindow(from, to);
		if (providerIds.isEmpty()) {
			return List.of();
		}
		Map<UUID, ProviderAvailabilityMatch> byId = new HashMap<>();
		List<UUID> distinct = List.copyOf(new java.util.LinkedHashSet<>(providerIds));
		for (int start = 0; start < distinct.size(); start += AvailabilityQueries.MAX_IDS) {
			List<UUID> chunk = distinct.subList(start, Math.min(start + AvailabilityQueries.MAX_IDS, distinct.size()));
			for (ProviderAvailabilityMatch match : matches(chunk, from, to)) {
				byId.put(match.providerId(), match);
			}
		}
		List<ProviderAvailabilityMatch> ordered = new ArrayList<>();
		for (UUID id : distinct) {
			ProviderAvailabilityMatch match = byId.get(id);
			if (match != null) {
				ordered.add(match);
			}
		}
		return ordered;
	}

	/**
	 * The market's ACTIVE providers whose calendar covers the whole of {@code [from, to)}: one
	 * window from the pattern or changed hours spans it, and no day it touches is a day off or
	 * approved leave. Ordered by ID.
	 * @throws IllegalArgumentException for an empty window, or one longer than {@link #MAX_WINDOW}
	 */
	@Transactional(readOnly = true)
	public List<UUID> findAvailableThroughout(Instant from, Instant to) {
		checkWindow(from, to);
		return matches(null, from, to).stream()
			.filter(match -> match.coversWindow() && !match.onLeave())
			.map(ProviderAvailabilityMatch::providerId)
			.toList();
	}

	private static void checkWindow(Instant from, Instant to) {
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
			throw new IllegalArgumentException("A window is longer than zero and at most " + MAX_WINDOW);
		}
	}

	private List<ProviderAvailabilityMatch> matches(@Nullable Collection<UUID> providerIds, Instant from, Instant to) {
		List<ActiveProviderRow> providers = this.queries.findActiveProviders(providerIds);
		if (providers.isEmpty()) {
			return List.of();
		}
		// Every zone's local dates of the window lie within its UTC dates widened by a day.
		LocalDate firstDate = LocalDate.ofInstant(from, ZoneOffset.UTC).minusDays(1);
		LocalDate lastDate = LocalDate.ofInstant(to, ZoneOffset.UTC).plusDays(1);
		Set<DayOfWeek> weekdays = EnumSet.noneOf(DayOfWeek.class);
		for (LocalDate date = firstDate; !date.isAfter(lastDate) && weekdays.size() < 7; date = date.plusDays(1)) {
			weekdays.add(date.getDayOfWeek());
		}
		Map<UUID, Map<DayOfWeek, List<TimeSlot>>> patterns = new HashMap<>();
		for (WeeklySlotRow row : this.queries.findWeeklySlots(providerIds, weekdays)) {
			patterns.computeIfAbsent(row.providerId(), key -> new EnumMap<>(DayOfWeek.class))
				.computeIfAbsent(row.day(), key -> new ArrayList<>())
				.add(new TimeSlot(row.startTime(), row.endTime()));
		}
		Map<UUID, Map<LocalDate, ExceptionDay>> exceptions = new HashMap<>();
		Map<UUID, Map<LocalDate, List<TimeSlot>>> exceptionSlots = new HashMap<>();
		Map<UUID, Map<LocalDate, ExceptionKind>> exceptionKinds = new HashMap<>();
		for (ExceptionRow row : this.queries.findExceptions(providerIds, firstDate, lastDate)) {
			exceptionKinds.computeIfAbsent(row.providerId(), key -> new LinkedHashMap<>()).put(row.date(), row.kind());
			List<TimeSlot> slots = exceptionSlots.computeIfAbsent(row.providerId(), key -> new LinkedHashMap<>())
				.computeIfAbsent(row.date(), key -> new ArrayList<>());
			if (row.startTime() != null && row.endTime() != null) {
				slots.add(new TimeSlot(row.startTime(), row.endTime()));
			}
		}
		exceptionKinds.forEach((providerId, kinds) -> kinds.forEach((date, kind) -> exceptions
			.computeIfAbsent(providerId, key -> new HashMap<>())
			.put(date, new ExceptionDay(kind, exceptionSlots.get(providerId).getOrDefault(date, List.of())))));
		Map<UUID, List<LeaveSpan>> leave = new HashMap<>();
		for (LeaveRow row : this.queries.findApprovedLeave(providerIds, firstDate, lastDate)) {
			leave.computeIfAbsent(row.providerId(), key -> new ArrayList<>())
				.add(new LeaveSpan(row.startsOn(), row.endsOn()));
		}
		ProviderTimeZones.Resolver resolver = this.zones.resolver();
		List<ProviderAvailabilityMatch> matches = new ArrayList<>();
		for (ActiveProviderRow provider : providers) {
			UUID id = provider.providerId();
			Inputs inputs = new Inputs(
					(provider.availabilityZone() != null) ? provider.availabilityZone() : resolver.of(provider.homeZoneId()),
					patterns.getOrDefault(id, Map.of()), exceptions.getOrDefault(id, Map.of()),
					leave.getOrDefault(id, List.of()));
			matches.add(AvailabilityExpansion.match(id, from, to, inputs));
		}
		return matches;
	}

}

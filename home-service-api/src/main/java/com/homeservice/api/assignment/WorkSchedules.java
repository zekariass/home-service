package com.homeservice.api.assignment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.provider.ProviderAvailabilityService;

/**
 * A provider's holds and commitments, day by day (assignment.yaml getAdminProviderWorkSchedule):
 * with the provider module's availability calendar, the provider's whole picture (Design §8.6).
 */
@Service
public class WorkSchedules {

	/** The default range: today and the next {@value} days. */
	public static final int DEFAULT_DAYS = 7;

	/** The most days a range may have, {@code from} and {@code to} included (the contract's "at most 31 days"). */
	public static final int MAX_DAYS = 31;

	private final ProviderAvailabilityService calendars;

	private final TimeBlockQueries blocks;

	private final MarketSettings markets;

	private final Clock clock;

	WorkSchedules(ProviderAvailabilityService calendars, TimeBlockQueries blocks, MarketSettings markets, Clock clock) {
		this.calendars = calendars;
		this.blocks = blocks;
		this.markets = markets;
		this.clock = clock;
	}

	/**
	 * The provider's active holds and commitments between two local dates in their time zone,
	 * inclusive; by default today to today plus {@value #DEFAULT_DAYS} days. A hold whose expiry has
	 * passed holds no time and is left out, as everywhere.
	 * @throws com.homeservice.api.provider.ProviderNotFoundException for a provider not in the market
	 * @throws InvalidDateRangeException when {@code to} is before {@code from} or the range has more
	 * than {@value #MAX_DAYS} days
	 */
	@Transactional(readOnly = true)
	public WorkScheduleView schedule(UUID providerId, @Nullable LocalDate from, @Nullable LocalDate to) {
		ZoneId zone = this.calendars.get(providerId).timeZone();
		Instant now = this.clock.instant();
		LocalDate first = (from != null) ? from : now.atZone(zone).toLocalDate();
		LocalDate last = (to != null) ? to : first.plusDays(DEFAULT_DAYS);
		if (last.isBefore(first)) {
			throw new InvalidDateRangeException("to is before from");
		}
		if (ChronoUnit.DAYS.between(first, last) + 1 > MAX_DAYS) {
			throw new InvalidDateRangeException("the range has more than " + MAX_DAYS + " days");
		}
		int maxPerDay = this.markets.current().settings().maxAssignedMinutesPerDay();
		List<BlockRow> rows = this.blocks.findActive(List.of(providerId), first.atStartOfDay(zone).toInstant(),
				last.plusDays(1).atStartOfDay(zone).toInstant(), now);
		List<WorkScheduleView.Day> days = new ArrayList<>();
		for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
			Instant dayStart = day.atStartOfDay(zone).toInstant();
			Instant dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant();
			List<BlockRow> touching = rows.stream()
				.filter(row -> row.startsAt().isBefore(dayEnd) && row.blockedUntil().isAfter(dayStart))
				.toList();
			days.add(new WorkScheduleView.Day(day, CandidateSearch.minutes(touching, dayStart, dayEnd), maxPerDay,
					touching.stream().map(WorkSchedules::block).toList()));
		}
		return new WorkScheduleView(providerId, zone, first, last, days);
	}

	private static WorkScheduleView.Block block(BlockRow row) {
		boolean hold = TimeBlockKind.valueOf(row.kind()) == TimeBlockKind.HOLD;
		return new WorkScheduleView.Block(TimeBlockKind.valueOf(row.kind()), row.startsAt(), row.endsAt(),
				row.blockedUntil(), hold ? row.id() : null,
				hold ? ProviderHoldOwnerType.valueOf(row.ownerType()) : null, hold ? row.ownerId() : null,
				hold ? row.expiresAt() : null);
	}

}

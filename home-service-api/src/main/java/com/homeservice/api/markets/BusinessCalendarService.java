package com.homeservice.api.markets;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.persistence.BusinessHoursRepository;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.markets.persistence.PublicHolidayRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: the current market's public holidays, business hours and business-time
 * calculations for SLAs (Design §8.3, §13.1). Works in the caller's {@link MarketScope}.
 */
@Service
public class BusinessCalendarService {

	private final MarketRepository markets;

	private final BusinessHoursRepository businessHours;

	private final PublicHolidayRepository publicHolidays;

	private final Clock clock;

	BusinessCalendarService(MarketRepository markets, BusinessHoursRepository businessHours,
			PublicHolidayRepository publicHolidays, Clock clock) {
		this.markets = markets;
		this.businessHours = businessHours;
		this.publicHolidays = publicHolidays;
		this.clock = clock;
	}

	/**
	 * The current market's business calendar: its time zone, business hours and holidays.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	@Transactional(readOnly = true)
	public BusinessCalendar calendar() {
		UUID marketId = MarketScope.require();
		ZoneId zone = markets.findById(marketId).orElseThrow().getTimeZone();
		List<BusinessHoursInterval> week = businessHours.findAllByOrderByDayOfWeekAscOpensAtAsc()
			.stream()
			.map(MarketViews::of)
			.toList();
		return new BusinessCalendar(zone, week, new HolidayDates(findPublicHolidays()));
	}

	/** When {@code amount} of business time will have run from now (the injected {@code Clock}). */
	@Transactional(readOnly = true)
	public Instant businessDeadline(Duration amount) {
		return calendar().plus(clock.instant(), amount);
	}

	/** How much business time has run from {@code start} until now (the injected {@code Clock}). */
	@Transactional(readOnly = true)
	public Duration businessTimeSince(Instant start) {
		return calendar().between(start, clock.instant());
	}

	/** The current market's active public holidays with their date rules, ordered by code. */
	@Transactional(readOnly = true)
	public List<PublicHolidayView> findPublicHolidays() {
		MarketScope.require();
		return publicHolidays.findByActiveTrueOrderByCode().stream().map(MarketViews::of).toList();
	}

	/**
	 * The current market's public holidays in a Gregorian year, by date. Announced holidays appear
	 * only once administrators have entered that year's dates.
	 */
	@Transactional(readOnly = true)
	public SortedMap<LocalDate, List<PublicHolidayView>> publicHolidaysIn(int year) {
		SortedMap<LocalDate, List<PublicHolidayView>> byDate = new TreeMap<>();
		for (PublicHolidayView holiday : findPublicHolidays()) {
			holiday.datesIn(year).forEach(date -> byDate.computeIfAbsent(date, key -> new ArrayList<>()).add(holiday));
		}
		byDate.replaceAll((date, holidays) -> List.copyOf(holidays));
		return byDate;
	}

}

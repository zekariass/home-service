package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * Business time for SLAs from Ethiopia's seeded calendar (Plan P0.13): illustrative hours Monday to
 * Friday 08:00 to 17:00 in Africa/Addis_Ababa, and the seeded public holidays.
 */
@IntegrationTest
class BusinessCalendarIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID GENNA = UUID.fromString("01a2a7ec-221d-7030-aec7-196d666f3ede");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** A made-up announcement date for the test, not a real Genna date. */
	static final LocalDate TEST_ANNOUNCED_DATE = LocalDate.of(2029, 1, 8);

	@Autowired
	BusinessCalendarService calendars;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void restore() {
		clock.useSystemTime();
		jdbc.sql("delete from public_holiday_dates where public_holiday_id = ?").param(GENNA).update();
	}

	/**
	 * Plan P0.13 acceptance: "2 business hours from Friday 16:00" across a weekend and an Ethiopian
	 * public holiday. Enkutatash, seeded as Meskerem 1, is Monday 11 September 2028.
	 */
	@Test
	void twoBusinessHoursFromFriday1600AcrossTheWeekendAndEnkutatash() {
		Instant friday = at(2028, 9, 8, 16, 0);

		Instant deadline = MarketScope.call(ETHIOPIA, () -> calendars.calendar().plus(friday, Duration.ofHours(2)));

		assertThat(deadline).isEqualTo(at(2028, 9, 12, 9, 0));
	}

	@Test
	void theDeadlineFromNowUsesTheInjectedClock() {
		clock.fixAt(at(2028, 9, 8, 16, 0));

		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.businessDeadline(Duration.ofHours(2))))
			.isEqualTo(at(2028, 9, 12, 9, 0));

		clock.fixAt(at(2028, 9, 12, 9, 0));
		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.businessTimeSince(at(2028, 9, 8, 16, 0))))
			.isEqualTo(Duration.ofHours(2));
	}

	@Test
	void anAnnouncedHolidayCountsOnceAdministratorsHaveEnteredItsDate() {
		Instant friday = at(2029, 1, 5, 16, 0);
		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.calendar().plus(friday, Duration.ofHours(2))))
			.isEqualTo(at(2029, 1, 8, 9, 0));

		jdbc.sql("insert into public_holiday_dates (public_holiday_id, observed_on) values (?, ?)")
			.param(GENNA)
			.param(TEST_ANNOUNCED_DATE)
			.update();

		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.calendar().plus(friday, Duration.ofHours(2))))
			.isEqualTo(at(2029, 1, 9, 9, 0));
		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.publicHolidaysIn(2029)).get(TEST_ANNOUNCED_DATE))
			.extracting(PublicHolidayView::code)
			.containsExactly("GENNA");
	}

	static Instant at(int year, int month, int day, int hour, int minute) {
		return LocalDateTime.of(year, month, day, hour, minute).atZone(ADDIS_ABABA).toInstant();
	}

}

package com.homeservice.api.markets.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Business hours ({@code time}) and announced holiday dates ({@code date}) are local values in the
 * market's time zone. Hibernate must write and read them unchanged, whatever the JVM's default time
 * zone. With {@code hibernate.jdbc.time_zone=UTC} and the legacy {@code java.sql.Time} binding,
 * business hours were shifted by the default zone's offset (08:00 read as 22:00 in UTC-10). The
 * test JVM runs in a non-UTC zone (the surefire configuration in {@code pom.xml}), so these tests
 * fail if that binding comes back. Dates take the same legacy path and are checked the same way.
 */
@IntegrationTest
class LocalDateAndTimeColumnsIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID GENNA = UUID.fromString("01a2a7ec-221d-7030-aec7-196d666f3ede");

	/** A made-up announcement date for the test, not a real Genna date. */
	static final LocalDate TEST_ANNOUNCED_DATE = LocalDate.of(2029, 1, 8);

	@Autowired
	BusinessHoursRepository businessHours;

	@Autowired
	PublicHolidayRepository publicHolidays;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void restoreSeedData() {
		jdbc.sql("delete from business_hours where market_id = ?").param(UGANDA).update();
		jdbc.sql("delete from public_holiday_dates where public_holiday_id = ?").param(GENNA).update();
	}

	@Test
	void seededBusinessHoursAreReadAsStored() {
		assertThat(MarketScope.call(ETHIOPIA, () -> businessHours.findAllByOrderByDayOfWeekAscOpensAtAsc()))
			.hasSize(5)
			.allSatisfy(interval -> {
				assertThat(interval.getOpensAt()).isEqualTo(LocalTime.of(8, 0));
				assertThat(interval.getClosesAt()).isEqualTo(LocalTime.of(17, 0));
			});
	}

	@Test
	void businessHoursAreWrittenAsGiven() {
		BusinessHoursEntity saved = MarketScope.call(UGANDA, () -> businessHours
			.save(new BusinessHoursEntity(DayOfWeek.SATURDAY, LocalTime.of(9, 30), LocalTime.of(12, 45), true)));

		assertThat(jdbc.sql("select opens_at::text || '-' || closes_at::text from business_hours where id = ?")
			.param(saved.getId())
			.query(String.class)
			.single()).isEqualTo("09:30:00-12:45:00");
		assertThat(MarketScope.call(UGANDA, () -> businessHours.findById(saved.getId()).orElseThrow()))
			.satisfies(interval -> {
				assertThat(interval.getOpensAt()).isEqualTo(LocalTime.of(9, 30));
				assertThat(interval.getClosesAt()).isEqualTo(LocalTime.of(12, 45));
			});
	}

	@Test
	void announcedHolidayDatesAreWrittenAndReadAsGiven() {
		MarketScope.run(ETHIOPIA, () -> transaction
			.executeWithoutResult(status -> publicHolidays.findById(GENNA).orElseThrow().announce(TEST_ANNOUNCED_DATE)));

		assertThat(jdbc.sql("select observed_on::text from public_holiday_dates where public_holiday_id = ?")
			.param(GENNA)
			.query(String.class)
			.single()).isEqualTo("2029-01-08");
		assertThat(MarketScope.call(ETHIOPIA, () -> publicHolidays.findByActiveTrueOrderByCode()))
			.filteredOn(holiday -> holiday.getCode().equals("GENNA"))
			.singleElement()
			.satisfies(genna -> assertThat(genna.getAnnouncedDates()).containsExactly(TEST_ANNOUNCED_DATE));
	}

}

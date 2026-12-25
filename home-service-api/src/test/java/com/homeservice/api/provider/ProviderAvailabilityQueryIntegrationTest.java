package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.UGANDA;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.persistence.AvailabilityQueries;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;

/**
 * The availability query assignment uses (P1.C1): only ACTIVE providers of the caller's market,
 * with leave, days off and changed hours applied, and fast enough for a launch city.
 */
@IntegrationTest
class ProviderAvailabilityQueryIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate MONDAY = LocalDate.parse("2027-01-11");

	/** Monday 09:00 to 11:00 in Addis Ababa (UTC+3). */
	static final Instant FROM = Instant.parse("2027-01-11T06:00:00Z");

	static final Instant TO = Instant.parse("2027-01-11T08:00:00Z");

	static final List<WeeklySlot> MONDAY_MORNING = List
		.of(new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(12, 0)));

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ProviderAvailabilityQuery query;

	@Autowired
	AvailabilityQueries queries;

	ProviderFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	UUID activeWithMondayMornings() {
		UUID id = this.fixtures.active().id();
		this.fixtures.weeklyPattern(id, MONDAY_MORNING);
		return id;
	}

	@Test
	void onlyActiveProvidersAreAvailable() {
		UUID active = activeWithMondayMornings();
		UUID applicant = this.fixtures.applicant().id();
		this.fixtures.weeklyPattern(applicant, MONDAY_MORNING);
		UUID suspended = activeWithMondayMornings();
		this.fixtures.forceStatus(suspended, ProviderStatus.SUSPENDED);
		UUID offboarded = activeWithMondayMornings();
		this.fixtures.forceStatus(offboarded, ProviderStatus.OFFBOARDED);

		assertThat(inEthiopia(() -> this.query.findAvailableThroughout(FROM, TO))).containsExactly(active);
		assertThat(inEthiopia(() -> this.query.availability(List.of(applicant, active, suspended, offboarded), FROM, TO)))
			.singleElement()
			.satisfies(match -> {
				assertThat(match.providerId()).isEqualTo(active);
				assertThat(match.coversWindow()).isTrue();
				assertThat(match.onLeave()).isFalse();
				assertThat(match.windows()).containsExactly(new AvailabilityWindow(FROM, TO));
			});
	}

	@Test
	void leaveAndDaysOffBlockTheDayAndChangedHoursReplaceThePattern() {
		UUID available = activeWithMondayMornings();
		UUID onLeave = activeWithMondayMornings();
		this.fixtures.approvedLeave(onLeave, MONDAY, MONDAY);
		UUID dayOff = activeWithMondayMornings();
		inEthiopia(() -> this.fixtures.availability.addException(dayOff, 1, MONDAY, ExceptionKind.DAY_OFF, List.of(),
				STAFF));
		UUID afternoon = activeWithMondayMornings();
		inEthiopia(() -> this.fixtures.availability.addException(afternoon, 1, MONDAY, ExceptionKind.CHANGED_HOURS,
				List.of(new TimeSlot(LocalTime.of(14, 0), LocalTime.of(16, 0))), STAFF));
		// A provider who asked for leave that is not yet approved is still available.
		UUID requested = activeWithMondayMornings();
		this.fixtures.leaveRequest(requested, MONDAY, MONDAY);

		assertThat(inEthiopia(() -> this.query.findAvailableThroughout(FROM, TO)))
			.containsExactlyInAnyOrder(available, requested);
		assertThat(inEthiopia(() -> this.query.findAvailableThroughout(Instant.parse("2027-01-11T11:00:00Z"),
				Instant.parse("2027-01-11T13:00:00Z"))))
			.containsExactly(afternoon);
		assertThat(inEthiopia(() -> this.query.availability(List.of(onLeave, dayOff), FROM, TO)))
			.extracting(ProviderAvailabilityMatch::providerId, ProviderAvailabilityMatch::onLeave,
					match -> match.windows().isEmpty())
			.containsExactly(org.assertj.core.groups.Tuple.tuple(onLeave, true, true),
					org.assertj.core.groups.Tuple.tuple(dayOff, false, true));
	}

	@Test
	void aWindowPartlyOutsideTheSlotsIsNotCoveredButShowsWhatIsAvailable() {
		UUID id = activeWithMondayMornings();
		Instant until = Instant.parse("2027-01-11T10:00:00Z");

		assertThat(inEthiopia(() -> this.query.findAvailableThroughout(FROM, until))).isEmpty();
		assertThat(inEthiopia(() -> this.query.availability(List.of(id), FROM, until))).singleElement()
			.satisfies(match -> assertThat(match.windows())
				.containsExactly(new AvailabilityWindow(FROM, Instant.parse("2027-01-11T09:00:00Z"))));
	}

	@Test
	void theQueryIsScopedToTheCallersMarket() {
		UUID ethiopian = activeWithMondayMornings();

		assertThat(MarketScope.call(UGANDA, () -> this.query.findAvailableThroughout(FROM, TO))).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> this.query.availability(List.of(ethiopian), FROM, TO))).isEmpty();
		assertThatThrownBy(() -> this.query.findAvailableThroughout(FROM, TO))
			.isInstanceOf(MarketScopeRequiredException.class);
	}

	/**
	 * Each bulk statement binds the caller's market: a Ugandan provider's slots, exceptions and
	 * leave, written directly, are not read in Ethiopia, even by ID, and are read in Uganda.
	 */
	@Test
	void everyBulkStatementIsLimitedToTheCallersMarket() {
		UUID ugandan = insertUgandanProviderWithMondayRows();
		List<UUID> ids = List.of(ugandan);
		java.util.Set<DayOfWeek> week = java.util.EnumSet.allOf(DayOfWeek.class);

		for (List<UUID> given : java.util.Arrays.asList(null, ids)) {
			assertThat(inEthiopia(() -> this.queries.findActiveProviders(given))).isEmpty();
			assertThat(inEthiopia(() -> this.queries.findWeeklySlots(given, week))).isEmpty();
			assertThat(inEthiopia(() -> this.queries.findExceptions(given, MONDAY, MONDAY))).isEmpty();
			assertThat(inEthiopia(() -> this.queries.findApprovedLeave(given, MONDAY, MONDAY))).isEmpty();
		}
		assertThat(MarketScope.call(UGANDA, () -> this.queries.findActiveProviders(ids))).hasSize(1);
		assertThat(MarketScope.call(UGANDA, () -> this.queries.findWeeklySlots(ids, week))).hasSize(1);
		assertThat(MarketScope.call(UGANDA, () -> this.queries.findExceptions(ids, MONDAY, MONDAY))).hasSize(1);
		assertThat(MarketScope.call(UGANDA, () -> this.queries.findApprovedLeave(ids, MONDAY, MONDAY))).hasSize(1);
	}

	@Test
	void moreIdsThanOneStatementTakesAreReadInChunks() {
		UUID active = activeWithMondayMornings();
		List<UUID> ids = new java.util.ArrayList<>();
		for (int i = 0; i < 2 * AvailabilityQueries.MAX_IDS + 1; i++) {
			ids.add(com.homeservice.api.shared.id.UuidV7.next());
		}
		ids.set(AvailabilityQueries.MAX_IDS + 5, active);

		assertThat(inEthiopia(() -> this.query.availability(ids, FROM, TO))).extracting(ProviderAvailabilityMatch::providerId)
			.containsExactly(active);
		assertThatThrownBy(() -> inEthiopia(() -> this.queries.findActiveProviders(ids)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private UUID insertUgandanProviderWithMondayRows() {
		UUID id = com.homeservice.api.shared.id.UuidV7.next();
		Timestamp now = Timestamp.from(NOW);
		this.fixtures.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, created_by_type, version, created_at,
				    updated_at)
				values (:id, :market, 'UQ000001', 'ACTIVE', :now, 'WALK_IN', 'Test Provider Uganda', 'Uganda',
				    '+256700000001', '{en}', '{cleaning}', 'SYSTEM', 0, :now, :now)
				""").param("id", id).param("market", UGANDA).param("now", now).update();
		this.fixtures.jdbc.sql("""
				insert into provider_weekly_slots (id, market_id, provider_id, weekday, start_time, end_time, version,
				    created_at, updated_at)
				values (gen_random_uuid(), :market, :id, 'MONDAY', time '08:00', time '12:00', 0, :now, :now)
				""").param("id", id).param("market", UGANDA).param("now", now).update();
		this.fixtures.jdbc.sql("""
				insert into provider_availability_exceptions (id, market_id, provider_id, exception_date, kind,
				    created_by_type, version, created_at, updated_at)
				values (gen_random_uuid(), :market, :id, :monday, 'DAY_OFF', 'SYSTEM', 0, :now, :now)
				""").param("id", id).param("market", UGANDA).param("monday", MONDAY).param("now", now).update();
		this.fixtures.jdbc.sql("""
				insert into provider_leave_requests (id, market_id, provider_id, starts_on, ends_on, status,
				    requested_by_type, requested_at, version, created_at, updated_at)
				values (gen_random_uuid(), :market, :id, :monday, :monday, 'APPROVED', 'SYSTEM', :now, 0, :now, :now)
				""").param("id", id).param("market", UGANDA).param("monday", MONDAY).param("now", now).update();
		return id;
	}

	@Test
	void aWindowIsLongerThanZeroAndAtMostThirtyFiveDays() {
		assertThatThrownBy(() -> inEthiopia(() -> this.query.findAvailableThroughout(FROM, FROM)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.query.findAvailableThroughout(FROM, FROM.plus(Duration.ofDays(36)))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(inEthiopia(() -> this.query.findAvailableThroughout(FROM, FROM.plus(Duration.ofDays(35))))).isEmpty();
	}

	/**
	 * 2,000 ACTIVE providers, written directly in a few statements, each available on Monday
	 * mornings, a quarter of them with that Monday off. The query reads them in four statements
	 * and expands them in memory; the bound is generous so that a slow CI machine passes, and
	 * fails only if the query stops being bulk (one statement per provider takes seconds here).
	 */
	@Test
	void twoThousandProvidersAreAnsweredQuickly() {
		seedProviders(2_000);

		inEthiopia(() -> this.query.findAvailableThroughout(FROM, TO));
		long started = System.nanoTime();
		List<UUID> available = inEthiopia(() -> this.query.findAvailableThroughout(FROM, TO));
		Duration took = Duration.ofNanos(System.nanoTime() - started);

		assertThat(available).hasSize(1_500);
		assertThat(took).isLessThan(Duration.ofSeconds(3));
	}

	private void seedProviders(int count) {
		Timestamp now = Timestamp.from(NOW);
		this.fixtures.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, created_by_type, version, created_at,
				    updated_at)
				select gen_random_uuid(), :market, 'PQ' || lpad(n::text, 6, '0'), 'ACTIVE', :now, 'WALK_IN',
				    'Test Provider Seed', 'Seed', '+2519' || lpad(n::text, 8, '0'), '{am}', '{cleaning}', 'SYSTEM', 0,
				    :now, :now
				from generate_series(1, :count) as n
				""").param("market", ETHIOPIA).param("now", now).param("count", count).update();
		this.fixtures.jdbc.sql("""
				insert into provider_availabilities (id, market_id, provider_id, time_zone, changed_at, updated_by_type,
				    version, created_at, updated_at)
				select gen_random_uuid(), market_id, id, 'Africa/Addis_Ababa', :now, 'SYSTEM', 1, :now, :now
				from providers where market_id = :market and reference like 'PQ%'
				""").param("market", ETHIOPIA).param("now", now).update();
		this.fixtures.jdbc.sql("""
				insert into provider_weekly_slots (id, market_id, provider_id, weekday, start_time, end_time, version,
				    created_at, updated_at)
				select gen_random_uuid(), market_id, id, day, time '08:00', time '12:00', 0, :now, :now
				from providers, unnest(array['MONDAY', 'TUESDAY', 'WEDNESDAY']) as day
				where market_id = :market and reference like 'PQ%'
				""").param("market", ETHIOPIA).param("now", now).update();
		this.fixtures.jdbc.sql("""
				insert into provider_availability_exceptions (id, market_id, provider_id, exception_date, kind,
				    created_by_type, version, created_at, updated_at)
				select gen_random_uuid(), market_id, id, :monday, 'DAY_OFF', 'SYSTEM', 0, :now, :now
				from providers
				where market_id = :market and reference like 'PQ%' and substr(reference, 3)::int % 4 = 0
				""").param("market", ETHIOPIA).param("now", now).param("monday", MONDAY).update();
	}

}

package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.UGANDA;
import static com.homeservice.api.assignment.AssignmentTestData.cleaner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.persistence.SearchPointQueries;
import com.homeservice.api.assignment.persistence.SearchPointQueries.RoundedDistance;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * Assignment's JDBC reads see only the current market (AGENTS.md section 6, step 5: JdbcClient is
 * not scoped by Hibernate, so each statement binds {@code :marketId}): a search point and a time
 * block of another market, at the same place and time, are invisible. Also the work schedule's range
 * limit (at most 31 days, both ends included).
 */
@IntegrationTest
class AssignmentScopingIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	SearchPointQueries points;

	@Autowired
	TimeBlockQueries blocks;

	@Autowired
	WorkSchedules schedules;

	@Autowired
	TestClock clock;

	AssignmentTestData data;

	/** A provider ID of the other market; assignment's tables hold no foreign key to providers. */
	final UUID ugandan = UuidV7.next();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new AssignmentTestData(this.context);
	}

	@AfterEach
	void tearDown() {
		this.jdbc.sql("delete from provider_search_points where provider_id = :id").param("id", this.ugandan).update();
		this.jdbc.sql("delete from provider_time_blocks where provider_id = :id").param("id", this.ugandan).update();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void anotherMarketsSearchPointsAndBlocksAreInvisible() {
		Timestamp at = Timestamp.from(NOW);
		this.jdbc.sql("""
				insert into provider_search_points (id, market_id, provider_id, point, drawn_at, review_required, version,
				    created_at, updated_at)
				values (:id, :market, :provider, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography, :now,
				    false, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", UGANDA)
			.param("provider", this.ugandan)
			.param("longitude", BOLE_PIN.longitude())
			.param("latitude", BOLE_PIN.latitude())
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_time_blocks (id, market_id, provider_id, kind, owner_type, owner_id, offer_version,
				    starts_at, ends_at, buffer_minutes, blocked_until, active, hold_status, expires_at, version, created_at,
				    updated_at)
				values (:id, :market, :provider, 'HOLD', 'OFFER_VERSION', :owner, 1, :starts, :ends, 0, :ends, true,
				    'ACTIVE', :expires, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", UGANDA)
			.param("provider", this.ugandan)
			.param("owner", UuidV7.next())
			.param("starts", Timestamp.from(STARTS))
			.param("ends", Timestamp.from(STARTS.plus(Duration.ofHours(2))))
			.param("expires", Timestamp.from(NOW.plus(Duration.ofDays(1))))
			.param("now", at)
			.update();
		Instant from = STARTS.minus(Duration.ofDays(1));
		Instant to = STARTS.plus(Duration.ofDays(1));

		assertThat(MarketScope.call(UGANDA, () -> providers(this.points
			.within(BOLE_PIN.latitude(), BOLE_PIN.longitude(), 1_000, 500)))).as("seen in its own market")
			.contains(this.ugandan);
		assertThat(MarketScope.call(UGANDA, () -> this.blocks.findActive(List.of(this.ugandan), from, to, NOW)))
			.as("seen in its own market")
			.hasSize(1);
		assertThat(MarketScope.call(ETHIOPIA, () -> providers(this.points
			.within(BOLE_PIN.latitude(), BOLE_PIN.longitude(), 1_000, 500)))).doesNotContain(this.ugandan);
		assertThat(MarketScope.call(ETHIOPIA, () -> this.blocks.findActive(List.of(this.ugandan), from, to, NOW)))
			.isEmpty();
	}

	private static List<UUID> providers(List<RoundedDistance> found) {
		return found.stream().map(RoundedDistance::providerId).toList();
	}

	@Test
	void aWorkScheduleCoversAtMostThirtyOneDaysBothEndsIncluded() {
		UUID provider = this.data.provider(cleaner("Schedule", BOLE_PIN), NOW);
		LocalDate first = LocalDate.of(2033, 5, 2);

		assertThat(MarketScope.call(ETHIOPIA, () -> this.schedules.schedule(provider, first, first.plusDays(30)))
			.days()).hasSize(31);
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.schedules.schedule(provider, first, first.plusDays(31))))
			.isInstanceOf(InvalidDateRangeException.class);
	}

}

package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE;
import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * Done-when 2: the candidate search answers in under one second at the 95th percentile on a
 * generated dataset the size of a launch city (no real data): 3,000 ACTIVE cleaners spread over
 * about 30 by 30 km around Bole, all eligible, half of them covering Bole, a fifth of them with a
 * hold at the searched time, so about a thousand are within the default radius. The first search
 * draws every provider's search point and is not measured (it happens once per provider, ever);
 * then 20 searches, alternating the two sorts, are timed through the service.
 */
@IntegrationTest
class CandidateSearchPerformanceIntegrationTest {

	private static final Logger log = LoggerFactory.getLogger(CandidateSearchPerformanceIntegrationTest.class);

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	static final int PROVIDERS = 3_000;

	static final int MEASURED = 20;

	@Autowired
	ApplicationContext context;

	@Autowired
	CandidateSearch search;

	@Autowired
	TestClock clock;

	AssignmentTestData data;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new AssignmentTestData(this.context);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void theSearchAnswersInUnderASecondAtTheNinetyFifthPercentile() {
		List<UUID> providers = this.data.seedCity(PROVIDERS, NOW);
		holdEveryFifth(providers);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", UuidV7.next(), "am");
		UUID staff = UuidV7.next();

		CandidateSearchView first = run(requestId, staff, CandidateSort.SCORE);
		assertThat(first.candidates()).hasSize(20);
		assertThat(first.notAssignable()).isNotEmpty();

		List<Long> millis = new ArrayList<>();
		for (int i = 0; i < MEASURED; i++) {
			long started = System.nanoTime();
			CandidateSearchView result = run(requestId, staff, (i % 2 == 0) ? CandidateSort.SCORE : CandidateSort.DISTANCE);
			millis.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
			assertThat(result.candidates()).hasSize(20);
		}
		List<Long> sorted = millis.stream().sorted().toList();
		long p95 = sorted.get((int) Math.ceil(0.95 * sorted.size()) - 1);
		log.info("Candidate search over {} providers: p50 {} ms, p95 {} ms, max {} ms", PROVIDERS,
				sorted.get(sorted.size() / 2), p95, sorted.get(sorted.size() - 1));

		assertThat(Duration.ofMillis(p95)).isLessThan(Duration.ofSeconds(1));
	}

	private CandidateSearchView run(UUID requestId, UUID staff, CandidateSort sort) {
		CandidateQuery query = new CandidateQuery(new CandidateQuery.RequestTarget(requestId, STARTS, ENDS, null), null,
				List.of(), null, false, true, sort, 20);
		return MarketScope.call(ETHIOPIA, () -> this.search.search(query, new CandidateSearch.Caller(staff, false)));
	}

	/** A hold at the searched time for every fifth provider, written directly. */
	private void holdEveryFifth(List<UUID> providers) {
		Timestamp now = Timestamp.from(NOW);
		List<UUID> held = new ArrayList<>();
		for (int i = 0; i < providers.size(); i += 5) {
			held.add(providers.get(i));
		}
		UUID offer = this.data.offer();
		this.data.jdbc.sql("""
				insert into provider_time_blocks (id, market_id, provider_id, kind, owner_type, owner_id, offer_version,
				    starts_at, ends_at, buffer_minutes, blocked_until, active, hold_status, expires_at, version,
				    created_at, updated_at)
				select gen_random_uuid(), :market, p, 'HOLD', 'OFFER_VERSION', :offer, row_number() over (), :starts,
				    :ends, 30, :blocked, true, 'ACTIVE', :expires, 0, :now, :now
				from unnest(cast(:providers as uuid[])) as p""")
			.param("market", ETHIOPIA)
			.param("offer", offer)
			.param("starts", Timestamp.from(STARTS))
			.param("ends", Timestamp.from(ENDS))
			.param("blocked", Timestamp.from(ENDS.plus(Duration.ofMinutes(30))))
			.param("expires", Timestamp.from(NOW.plus(Duration.ofDays(1))))
			.param("now", now)
			.param("providers", "{" + String.join(",", held.stream().map(UUID::toString).toList()) + "}")
			.update();
	}

}

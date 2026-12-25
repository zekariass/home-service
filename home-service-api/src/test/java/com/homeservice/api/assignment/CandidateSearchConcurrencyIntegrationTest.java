package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE;
import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.cleaner;
import static com.homeservice.api.assignment.AssignmentTestData.offset;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * The candidate search under concurrency: the per-staff rate limit holds when one user's searches
 * arrive together, and a search point held for review during a search with vetting details neither
 * stalls the search on the market's audit chain nor loses the review.
 */
@IntegrationTest
class CandidateSearchConcurrencyIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	@Autowired
	ApplicationContext context;

	@Autowired
	CandidateSearch search;

	@Autowired
	AssignmentProperties properties;

	@Autowired
	TestClock clock;

	AssignmentTestData data;

	final UUID staffUser = UuidV7.next();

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

	/**
	 * With one search left in the hour, as many searches of the same staff user as may run at once
	 * start together: exactly one runs, every other is refused with 429, and the log holds the limit.
	 */
	@Test
	void parallelSearchesOfOneUserCannotPassTheLastFreeSearchTogether() throws Exception {
		this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		int limit = MarketScope.call(ETHIOPIA, () -> this.context.getBean(MarketSettings.class).current())
			.settings()
			.candidateSearchesPerStaffPerHour();
		for (int i = 0; i < limit - 1; i++) {
			this.data.jdbc.sql("""
					insert into candidate_searches (id, market_id, staff_user_id, searched_at)
					values (:id, :market, :staff, :at)""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("staff", this.staffUser)
				.param("at", Timestamp.from(NOW.minus(Duration.ofMinutes(10))))
				.update();
		}
		int parallel = this.properties.maxConcurrentSearches();
		CyclicBarrier start = new CyclicBarrier(parallel);
		ExecutorService pool = Executors.newFixedThreadPool(parallel);
		try {
			List<Future<Object>> attempts = new ArrayList<>();
			for (int i = 0; i < parallel; i++) {
				attempts.add(pool.submit(() -> {
					start.await(30, TimeUnit.SECONDS);
					try {
						return search(requestId, false);
					}
					catch (CandidateSearchRateLimitedException ex) {
						return ex;
					}
				}));
			}
			List<Object> outcomes = new ArrayList<>();
			for (Future<Object> attempt : attempts) {
				outcomes.add(attempt.get(120, TimeUnit.SECONDS));
			}

			assertThat(outcomes).filteredOn(CandidateSearchView.class::isInstance).hasSize(1);
			assertThat(outcomes).filteredOn(CandidateSearchRateLimitedException.class::isInstance)
				.hasSize(parallel - 1);
			assertThat(this.data.jdbc.sql("select count(*) from candidate_searches where staff_user_id = :staff")
				.param("staff", this.staffUser)
				.query(Integer.class)
				.single()).isEqualTo(limit);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/**
	 * The nearest provider's home left the annulus around their search point, over the yearly redraw
	 * cap, while staff with vetting details search an enhanced-safeguarding service: every eligibility
	 * check then appends to the market's AuditLog chain on another connection. The cap's own entry
	 * commits on its own, so the search finishes promptly, and the review stays recorded.
	 */
	@Test
	void aRedrawCapDuringASearchWithVettingDetailsNeitherStallsItNorIsLost() {
		String care = this.data.enhancedService(NOW);
		UUID nearest = this.data.provider(cleaner("Nearest", BOLE_PIN), NOW);
		List<UUID> others = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			others.add(this.data.provider(cleaner("Other", offset(BOLE_PIN, 1_500, 150 * i)), NOW));
		}
		UUID requestId = this.data.requestTarget(care, BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next());
		search(requestId, false);
		// The point at the home itself: the home is outside the annulus, and two redraws this year.
		this.data.pointAt(nearest, BOLE_PIN);
		for (int i = 0; i < 2; i++) {
			this.data.jdbc.sql("""
					insert into provider_search_point_redraws (id, market_id, provider_id, redrawn_at)
					values (:id, :market, :provider, :at)""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("provider", nearest)
				.param("at", Timestamp.from(NOW.minus(Duration.ofDays(30 + i))))
				.update();
		}

		long started = System.nanoTime();
		CandidateSearchView result = search(requestId, true);
		Duration took = Duration.ofNanos(System.nanoTime() - started);

		assertThat(took).as("no wait on the audit chain").isLessThan(Duration.ofSeconds(15));
		assertThat(result.notAssignable()).extracting(CandidateSearchView.NotAssignable::providerId)
			.doesNotContain(nearest)
			.containsAll(others);
		assertThat(this.data.jdbc.sql("select review_required from provider_search_points where provider_id = :id")
			.param("id", nearest)
			.query(Boolean.class)
			.single()).as("the review is kept").isTrue();
		assertThat(this.data.jdbc.sql("""
				select count(*) from audit_log where action = :action and target_id = :id""")
			.param("action", SearchPoints.REDRAW_LIMIT_ACTION)
			.param("id", nearest.toString())
			.query(Integer.class)
			.single()).isEqualTo(1);
	}

	private CandidateSearchView search(UUID requestId, boolean viewVetting) {
		CandidateQuery query = new CandidateQuery(new CandidateQuery.RequestTarget(requestId, STARTS, ENDS, null), null,
				List.of(), null, false, true, CandidateSort.SCORE, CandidateQuery.MAX_LIMIT);
		return MarketScope.call(ETHIOPIA,
				() -> this.search.search(query, new CandidateSearch.Caller(this.staffUser, viewVetting)));
	}

}

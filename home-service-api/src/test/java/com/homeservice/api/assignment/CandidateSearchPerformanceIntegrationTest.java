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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.SoftAssertions;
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
 * about 30 by 30 km around Bole, half of them covering Bole, a fifth of them with a hold at the
 * searched time, so about a thousand are within the default radius. The first search draws every
 * provider's search point and is not measured (it happens once per provider, ever). Three
 * measurements, each logged with its p50, p95 and maximum:
 * <ul>
 * <li>STANDARD: the standard-tier house-cleaning service, every provider eligible, 20 searches one
 * after another, alternating the two sorts. Asserted under 1 s at p95 (done-when 2).
 * <li>STANDARD, CONCURRENT: the same, {@value #PARALLEL} searches at a time (the
 * {@code max-concurrent-searches} of the configuration), 21 in all.
 * <li>WORST CASE, CONCURRENT: an enhanced-safeguarding service (every provider blocked until a
 * meet-and-greet is recorded, so {@code notAssignable} fills with eligibility checks), a caller with
 * vetting details (each check appends an access entry to the market's AuditLog chain), a third of
 * the providers missing the tier's vetting checks, {@value #PARALLEL} searches at a time.
 * </ul>
 * The two concurrent measurements are asserted under {@link #CONCURRENT_P95_LIMIT}: measured in CI,
 * not tuned locally. CI run 51861920670 (PR #79, head 45577c4) measured p95 280 ms standard, 641 ms
 * standard 3 at a time and 497 ms worst case 3 at a time; 1.5 s leaves about twice that for a loaded
 * runner.
 */
@IntegrationTest
class CandidateSearchPerformanceIntegrationTest {

	private static final Logger log = LoggerFactory.getLogger(CandidateSearchPerformanceIntegrationTest.class);

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	static final int PROVIDERS = 3_000;

	static final int MEASURED = 20;

	static final int PARALLEL = 3;

	static final int ROUNDS = 7;

	static final Duration CONCURRENT_P95_LIMIT = Duration.ofMillis(1_500);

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
	void theSearchAnswersInUnderASecondAtTheNinetyFifthPercentile() throws Exception {
		List<UUID> providers = this.data.seedCity(PROVIDERS, NOW);
		holdEveryFifth(providers);
		List<UUID> vetted = new ArrayList<>();
		for (int i = 0; i < providers.size(); i++) {
			if (i % 3 != 0) {
				vetted.add(providers.get(i));
			}
		}
		this.data.passEnhancedChecks(vetted, NOW);
		String care = this.data.enhancedService(NOW);
		UUID standard = this.data.requestTarget(BOLE_PIN, BOLE, "standard", UuidV7.next(), "am");
		UUID enhanced = this.data.requestTarget(care, BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next(), "am");

		CandidateSearchView first = run(standard, CandidateSort.SCORE, false);
		assertThat(first.candidates()).hasSize(20);
		assertThat(first.notAssignable()).isNotEmpty();
		CandidateSearchView worst = run(enhanced, CandidateSort.SCORE, true);
		assertThat(worst.candidates()).isEmpty();
		assertThat(worst.notAssignable()).hasSize(20);

		List<Long> sequential = new ArrayList<>();
		for (int i = 0; i < MEASURED; i++) {
			long started = System.nanoTime();
			CandidateSearchView result = run(standard, sort(i), false);
			sequential.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
			assertThat(result.candidates()).hasSize(20);
		}
		List<Long> concurrent = concurrently(standard, false);
		List<Long> worstCase = concurrently(enhanced, true);

		long standardP95 = report("standard", sequential);
		long concurrentP95 = report("standard, " + PARALLEL + " at a time", concurrent);
		long worstP95 = report("worst case (enhanced tier, vetting details), " + PARALLEL + " at a time", worstCase);

		SoftAssertions softly = new SoftAssertions();
		softly.assertThat(Duration.ofMillis(standardP95)).as("standard p95").isLessThan(Duration.ofSeconds(1));
		softly.assertThat(Duration.ofMillis(concurrentP95)).as("concurrent p95").isLessThan(CONCURRENT_P95_LIMIT);
		softly.assertThat(Duration.ofMillis(worstP95)).as("worst-case p95").isLessThan(CONCURRENT_P95_LIMIT);
		softly.assertAll();
	}

	private static CandidateSort sort(int i) {
		return (i % 2 == 0) ? CandidateSort.SCORE : CandidateSort.DISTANCE;
	}

	/** {@value #ROUNDS} rounds of {@value #PARALLEL} searches started together; each one's time. */
	private List<Long> concurrently(UUID requestId, boolean viewVetting) throws Exception {
		List<Long> millis = new ArrayList<>();
		ExecutorService pool = Executors.newFixedThreadPool(PARALLEL);
		try {
			for (int round = 0; round < ROUNDS; round++) {
				CyclicBarrier start = new CyclicBarrier(PARALLEL);
				List<Future<Long>> searches = new ArrayList<>();
				for (int i = 0; i < PARALLEL; i++) {
					CandidateSort sort = sort(round + i);
					searches.add(pool.submit(() -> {
						start.await(30, TimeUnit.SECONDS);
						long started = System.nanoTime();
						run(requestId, sort, viewVetting);
						return Duration.ofNanos(System.nanoTime() - started).toMillis();
					}));
				}
				for (Future<Long> timed : searches) {
					millis.add(timed.get(120, TimeUnit.SECONDS));
				}
			}
		}
		finally {
			pool.shutdownNow();
		}
		return millis;
	}

	private static long report(String scenario, List<Long> millis) {
		List<Long> sorted = millis.stream().sorted().toList();
		long p95 = sorted.get((int) Math.ceil(0.95 * sorted.size()) - 1);
		log.info("Candidate search over {} providers, {}: p50 {} ms, p95 {} ms, max {} ms ({} searches)", PROVIDERS,
				scenario, sorted.get(sorted.size() / 2), p95, sorted.get(sorted.size() - 1), sorted.size());
		return p95;
	}

	/** One search by a staff user of its own, so the hourly limit never applies. */
	private CandidateSearchView run(UUID requestId, CandidateSort sort, boolean viewVetting) {
		CandidateQuery query = new CandidateQuery(new CandidateQuery.RequestTarget(requestId, STARTS, ENDS, null), null,
				List.of(), null, false, true, sort, 20);
		return MarketScope.call(ETHIOPIA,
				() -> this.search.search(query, new CandidateSearch.Caller(UuidV7.next(), viewVetting)));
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

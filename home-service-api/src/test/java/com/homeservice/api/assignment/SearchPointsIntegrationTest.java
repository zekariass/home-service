package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.cleaner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderStatusChanged;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * The obfuscated search points (assignment.yaml CANDIDATE SEARCH, Q20): drawn in the annulus around
 * the home, kept while the home stays in the annulus around the point, redrawn when it leaves it, at
 * most the yearly cap, then held for review with an AuditLog entry, and deleted at offboarding.
 */
@IntegrationTest
class SearchPointsIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	SearchPoints points;

	@Autowired
	MarketSettings markets;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	@Autowired
	AuditLog audit;

	AssignmentTestData data;

	UUID provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new AssignmentTestData(this.context);
		this.provider = this.data.provider(cleaner("Almaz", BOLE_PIN), NOW);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	/** Repeated: every draw is random, and each must land in the annulus. */
	@RepeatedTest(5)
	void aPointIsDrawnBetweenTheMinimumAndTheMaximumOffsetFromTheHome() {
		ensure();

		assertThat(homeToPoint()).isBetween(999.0, 2001.0);
		assertThat(this.data.jdbc.sql("select count(*) from provider_search_point_redraws where provider_id = :id")
			.param("id", this.provider)
			.query(Integer.class)
			.single()).as("the first draw is not a redraw").isZero();
	}

	@Test
	void aHomeThatStaysInTheAnnulusKeepsThePointAndOneThatLeavesItRedrawsIt() {
		ensure();
		String drawn = point();

		moveHomeFromPoint(1500);
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.USABLE);
		assertThat(point()).isEqualTo(drawn);

		moveHomeFromPoint(5000);
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.CHANGED);
		assertThat(point()).isNotEqualTo(drawn);
		assertThat(homeToPoint()).isBetween(999.0, 2001.0);
	}

	@Test
	void redrawsOverTheYearlyCapHoldTheProviderForReview() {
		ensure();
		moveHomeFromPoint(5000);
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.CHANGED);
		moveHomeFromPoint(5000);
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.CHANGED);
		String kept = point();

		moveHomeFromPoint(5000);
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.NOT_AVAILABLE);

		assertThat(point()).as("the old point is kept").isEqualTo(kept);
		assertThat(reviewRequired()).isTrue();
		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.NOT_AVAILABLE);
		assertThat(this.data.jdbc.sql("""
				select count(*) from audit_log
				where action = :action and target_type = :type and target_id = :id and details::text not like '%atitude%'""")
			.param("action", SearchPoints.REDRAW_LIMIT_ACTION)
			.param("type", SearchPoints.POINT_TYPE)
			.param("id", this.provider.toString())
			.query(Integer.class)
			.single()).isEqualTo(1);
	}

	/**
	 * The cap appends to the market's AuditLog in a transaction of its own. A caller whose
	 * transaction already holds that chain would wait for itself; the bounded lock wait fails the
	 * reconcile instead, and the cap is not recorded.
	 */
	@Test
	void theCapInsideATransactionHoldingTheMarketsAuditChainFailsInsteadOfWaitingForever() {
		ensure();
		moveHomeFromPoint(5000);
		reconcile();
		moveHomeFromPoint(5000);
		reconcile();
		moveHomeFromPoint(5000);
		AssignmentProperties.Market settings = settings();
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<?> caller = pool.submit(() -> MarketScope.run(ETHIOPIA,
					() -> this.transactions.executeWithoutResult(status -> {
						this.audit.append(new AuditRecord(Actor.system("assignment-test"), "assignment.test-entry",
								"assignment.test-target", UuidV7.next().toString(), ETHIOPIA, Map.of()));
						this.points.reconcile(this.provider, settings);
					})));

			assertThatThrownBy(() -> caller.get(25, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(CannotAcquireLockException.class);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(reviewRequired()).as("the cap rolled back with its AuditLog entry").isFalse();
	}

	@Test
	void aProviderWithoutAHomeHasNoPoint() {
		this.data.jdbc.sql("""
				update providers set home_latitude = null, home_longitude = null, home_location_updated_at = null
				where id = :id""").param("id", this.provider).update();

		ensure();

		assertThat(reconcile()).isEqualTo(SearchPoints.Usability.NO_HOME);
		assertThat(pointCount()).isZero();
	}

	@Test
	void offboardingDeletesThePoint() throws InterruptedException {
		ensure();
		assertThat(pointCount()).isEqualTo(1);

		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.events.publishEvent(
				new ProviderStatusChanged(UuidV7.next(), ETHIOPIA, this.provider, ProviderStatus.ACTIVE,
						ProviderStatus.OFFBOARDED))));

		for (int i = 0; i < 100 && pointCount() > 0; i++) {
			Thread.sleep(100);
		}
		assertThat(pointCount()).isZero();
	}

	private void ensure() {
		MarketScope.run(ETHIOPIA, () -> this.transactions
			.executeWithoutResult(status -> this.points.ensure(Set.of(this.provider), settings())));
	}

	private SearchPoints.Usability reconcile() {
		return MarketScope.call(ETHIOPIA,
				() -> this.transactions.execute(status -> this.points.reconcile(this.provider, settings())));
	}

	private AssignmentProperties.Market settings() {
		return MarketScope.call(ETHIOPIA, () -> this.markets.current().settings());
	}

	/** Moves the home to {@code meters} from the current search point, to the north-east. */
	private void moveHomeFromPoint(int meters) {
		this.data.jdbc.sql("""
				update providers p
				   set home_latitude = round(ST_Y(ST_Project(s.point, :meters, radians(45))::geometry)::numeric, 6),
				       home_longitude = round(ST_X(ST_Project(s.point, :meters, radians(45))::geometry)::numeric, 6)
				  from provider_search_points s
				 where s.provider_id = p.id and p.id = :id""")
			.param("meters", (double) meters)
			.param("id", this.provider)
			.update();
	}

	private double homeToPoint() {
		return this.data.jdbc.sql("""
				select ST_Distance(s.point,
				    ST_SetSRID(ST_MakePoint(p.home_longitude::float8, p.home_latitude::float8), 4326)::geography)
				from provider_search_points s join providers p on p.id = s.provider_id
				where s.provider_id = :id""").param("id", this.provider).query(Double.class).single();
	}

	private String point() {
		return this.data.jdbc.sql("select ST_AsText(point) from provider_search_points where provider_id = :id")
			.param("id", this.provider)
			.query(String.class)
			.single();
	}

	private boolean reviewRequired() {
		return this.data.jdbc.sql("select review_required from provider_search_points where provider_id = :id")
			.param("id", this.provider)
			.query(Boolean.class)
			.single();
	}

	private int pointCount() {
		return this.data.jdbc.sql("select count(*) from provider_search_points where provider_id = :id")
			.param("id", this.provider)
			.query(Integer.class)
			.single();
	}

}

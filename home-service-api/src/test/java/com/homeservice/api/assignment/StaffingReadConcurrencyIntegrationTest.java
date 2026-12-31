package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * A staff view's staffing read derives the ACCEPTED providers' standings in the caller's
 * transaction, on the connection it already holds: as many concurrent reads as the pool has
 * connections, each inside a transaction, finish at once and show the right flags. (A standing read
 * in a transaction of its own needed a second connection per read: with the pool's connections all
 * held by the reads, every read waited for the pool's connection timeout and showed
 * PROVIDER_NOT_ELIGIBLE.)
 */
@IntegrationTest
class StaffingReadConcurrencyIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	/** As many as the pool's connections (spring.datasource.hikari.maximum-pool-size). */
	static final int READS = 20;

	/** Far below the pool's 30 s connection timeout, far above the reads' own time. */
	static final Duration FINISHED_WITHIN = Duration.ofSeconds(10);

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	StaffingService staffing;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	ExecutorService threads;

	final List<UUID> watched = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.threads = Executors.newFixedThreadPool(READS);
	}

	@AfterEach
	void tearDown() {
		this.threads.shutdownNow();
		ListenerCompletion.thenCleanUp(() -> ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30),
				() -> this.watched, () -> true), () -> {
					this.data.deleteAll();
					this.clock.useSystemTime();
				});
	}

	@Test
	void concurrentStaffReadsInsideTransactionsFinishAtOnceWithTheRightFlags() throws Exception {
		UUID eligible = this.data.cleaner("Abebe", 0, NOW);
		UUID suspended = this.data.cleaner("Bekele", 50, NOW);
		UUID eligibleOn = acceptedJob(eligible, VISIT_DAY);
		UUID suspendedOn = acceptedJob(suspended, VISIT_DAY.plusDays(1));
		this.jdbc.sql("UPDATE providers SET status = 'SUSPENDED' WHERE id = :id").param("id", suspended).update();
		CountDownLatch holding = new CountDownLatch(READS);

		long started = System.nanoTime();
		List<Future<List<StaffingAttention>>> reads = new ArrayList<>();
		for (int i = 0; i < READS; i++) {
			UUID occurrence = (i % 2 == 0) ? eligibleOn : suspendedOn;
			reads.add(this.threads.submit(() -> MarketScope.call(ETHIOPIA, () -> this.transactions.execute(tx -> {
				// The caller's transaction holds its connection, as a request's does, before the read.
				this.jdbc.sql("SELECT 1").query(Integer.class).single();
				holding.countDown();
				awaitQuietly(holding);
				return this.staffing.get(occurrence).slots().getFirst().attention();
			}))));
		}
		List<List<StaffingAttention>> flags = new ArrayList<>();
		for (Future<List<StaffingAttention>> read : reads) {
			flags.add(read.get(30, TimeUnit.SECONDS));
		}
		Duration took = Duration.ofNanos(System.nanoTime() - started);

		assertThat(took).isLessThan(FINISHED_WITHIN);
		for (int i = 0; i < READS; i++) {
			if (i % 2 == 0) {
				assertThat(flags.get(i)).isEmpty();
			}
			else {
				assertThat(flags.get(i)).containsExactly(StaffingAttention.PROVIDER_SUSPENDED);
			}
		}
	}

	private UUID acceptedJob(UUID provider, LocalDate day) {
		UUID occurrence = this.data.occurrence(day, LocalTime.of(10, 0), Duration.ofHours(2));
		this.watched.add(occurrence);
		this.watched.add(provider);
		long lockVersion = MarketScope.call(ETHIOPIA, () -> this.staffing.get(occurrence)).lockVersion();
		NewAssignment.RecordedAcceptance response = new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW);
		AssignmentView created = MarketScope.call(ETHIOPIA,
				() -> this.assignments.create(new NewAssignment(occurrence, lockVersion, occurrence, provider,
						AssignmentMode.RECORD_ACCEPTANCE, null, null, false, response), UuidV7.next(),
						"test-key-" + UuidV7.next(), "/api/v1/admin/occurrence-staffing/test/assignments"));
		this.watched.add(created.id());
		return occurrence;
	}

	/** Waits until every read holds its connection, or a few seconds (other work may hold some). */
	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(3, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}

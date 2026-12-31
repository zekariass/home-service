package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * A reaction to another module's event never waits on a request (assignment.yaml CONCURRENCY;
 * {@link AssignmentReactions#LOCK_WAIT}): while a request holds the timer row it is cancelling, or
 * the staffing record it is changing, the reaction gives up within its bounded lock wait, with a
 * {@link PessimisticLockingFailureException} that makes the listener be delivered again, and the
 * redelivery after the request has finished does the work.
 */
@IntegrationTest
class AssignmentReactionsConcurrencyIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: outside the illustrative quiet hours. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	/** Well above the reaction's bounded wait, well below the time the request holds its lock. */
	static final Duration GIVES_UP_WITHIN = Duration.ofSeconds(5);

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	AssignmentReactions reactions;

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

	UUID provider;

	UUID occurrence;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.threads = Executors.newFixedThreadPool(2);
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.occurrence = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
	}

	@AfterEach
	void tearDown() {
		this.threads.shutdownNow();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void aReactionGivesUpWhileARequestHoldsTheTimerItCancels() throws Exception {
		AssignmentView offered = offer();
		this.data.occurrenceStatus(this.occurrence, OccurrenceStatus.CANCELLED);

		whileHeld("SELECT id FROM shared_timer WHERE target_id = :id AND action = '" + AssignmentService.RESPONSE_ACTION
				+ "' FOR UPDATE", offered.id());

		redeliver();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.CANCELLED);
	}

	@Test
	void aReactionGivesUpWhileARequestHoldsTheStaffingRecord() throws Exception {
		AssignmentView offered = offer();
		this.data.occurrenceStatus(this.occurrence, OccurrenceStatus.CANCELLED);

		whileHeld("SELECT id FROM assignment_staffing_records WHERE id = :id FOR UPDATE", this.occurrence);

		redeliver();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.CANCELLED);
	}

	@Test
	void aReactionLeavesAnAssignmentThatChangedBeforeItsLock() throws Exception {
		AssignmentView offered = offer();
		this.data.occurrenceStatus(this.occurrence, OccurrenceStatus.CANCELLED);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		// A request holds the staffing record and, while the reaction (which read the offer as open)
		// waits for it, records the provider's decline, well inside the reaction's bounded wait.
		Future<?> request = this.threads.submit(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("SELECT id FROM assignment_staffing_records WHERE id = :id FOR UPDATE")
				.param("id", this.occurrence)
				.query(UUID.class)
				.single();
			locked.countDown();
			await(proceed);
			this.jdbc.sql("""
					UPDATE assignments SET status = 'DECLINED', ended_at = :at, end_reason = 'PROVIDER_DECLINED',
					    version = version + 1
					WHERE id = :id""").param("at", java.sql.Timestamp.from(NOW)).param("id", offered.id()).update();
		}));
		assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
		Future<?> reaction = this.threads.submit(this::redeliver);
		awaitWaitingForALock();
		proceed.countDown();

		request.get(30, TimeUnit.SECONDS);
		reaction.get(30, TimeUnit.SECONDS);
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.DECLINED);
	}

	// ---- Helpers ----

	/** Waits until a transaction waits for a row lock (at most 10 s). */
	private void awaitWaitingForALock() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			long waiting = this.jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(5);
		}
		throw new AssertionError("Nothing waited for the held lock");
	}

	/**
	 * Holds the row the query locks in a transaction (as a request mid-step does) and runs the
	 * reaction meanwhile: it must fail within {@link #GIVES_UP_WITHIN} while the row is still held,
	 * and change nothing.
	 */
	private void whileHeld(String lockQuery, UUID id) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Future<?> request = this.threads.submit(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql(lockQuery).param("id", id).query(UUID.class).single();
			locked.countDown();
			await(release);
		}));
		assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
		try {
			Future<?> reaction = this.threads.submit(this::redeliver);
			Throwable failure;
			try {
				reaction.get(GIVES_UP_WITHIN.toMillis(), TimeUnit.MILLISECONDS);
				failure = null;
			}
			catch (ExecutionException ex) {
				failure = ex.getCause();
			}
			catch (TimeoutException ex) {
				throw new AssertionError("The reaction waited for the request's lock", ex);
			}
			assertThat(failure).isInstanceOf(PessimisticLockingFailureException.class);
			assertThat(get(offeredId()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		}
		finally {
			release.countDown();
		}
		request.get(30, TimeUnit.SECONDS);
	}

	private void redeliver() {
		MarketScope.run(ETHIOPIA, () -> this.reactions.occurrencesChanged(List.of(this.occurrence), List.of()));
	}

	private AssignmentView offer() {
		long lockVersion = MarketScope.call(ETHIOPIA, () -> this.staffing.get(this.occurrence)).lockVersion();
		return MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(this.occurrence, lockVersion,
				this.occurrence, this.provider, AssignmentMode.OFFER, null, null, false, null), UuidV7.next(),
				"test-key-" + UuidV7.next(), "/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	private UUID offeredId() {
		return this.jdbc.sql("SELECT id FROM assignments WHERE occurrence_id = :id")
			.param("id", this.occurrence)
			.query(UUID.class)
			.single();
	}

	private AssignmentView get(UUID assignmentId) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.get(assignmentId));
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Not released within 30 s");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}

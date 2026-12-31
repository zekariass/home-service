package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * The provider's answers against other transactions on the same rows (assignment.yaml CONCURRENCY;
 * the lock order of {@link AssignmentService}): an answer takes the assignment's timer rows (step 0)
 * before the staffing record (step 1), as the timer runner does, so a transaction that holds the
 * offer-response timer and then takes the staffing record and the assignment never deadlocks with
 * it; and a withdrawal decides on the status it reads under the locks, not on the one it read before.
 */
@IntegrationTest
class ProviderAnswerConcurrencyIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: outside the illustrative quiet hours. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	static final String PATH = "/api/v1/provider/job-offers/test/acceptance";

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	ProviderJobService jobs;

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

	UUID staff;

	UUID provider;

	UUID account;

	UUID occurrence;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.threads = Executors.newFixedThreadPool(4);
		this.staff = UuidV7.next();
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.account = UuidV7.next();
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", this.account)
			.param("id", this.provider)
			.update();
		this.occurrence = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
	}

	@AfterEach
	void tearDown() {
		this.threads.shutdownNow();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void anAcceptanceTakesTheTimerBeforeTheStaffingRecord() throws Exception {
		AssignmentView offered = create(AssignmentMode.OFFER, null);

		Future<?> holder = holdTimerThenRecord(offered.id(), () -> MarketScope.run(ETHIOPIA,
				() -> this.jobs.accept(this.account, offered.id(), null, "test-key-" + UuidV7.next(), PATH)));

		assertThat(failure(holder)).as("the transaction holding the timer").isNull();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void aDeclineTakesTheTimerBeforeTheStaffingRecord() throws Exception {
		AssignmentView offered = create(AssignmentMode.OFFER, null);

		Future<?> holder = holdTimerThenRecord(offered.id(), () -> MarketScope.run(ETHIOPIA,
				() -> this.jobs.decline(this.account, offered.id(), null, null, "test-key-" + UuidV7.next(), PATH)));

		assertThat(failure(holder)).as("the transaction holding the timer").isNull();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.DECLINED);
	}

	@Test
	void aWithdrawalDecidesOnTheStatusUnderTheLocks() throws Exception {
		AssignmentView accepted = create(AssignmentMode.RECORD_ACCEPTANCE,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		// Another transaction holds the staffing record and, while the withdrawal waits for it (having
		// read the assignment as ACCEPTED), releases the assignment.
		Future<?> releaser = this.threads.submit(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("SELECT id FROM assignment_staffing_records WHERE id = :id FOR UPDATE")
				.param("id", this.occurrence)
				.query(UUID.class)
				.single();
			locked.countDown();
			await(proceed);
			this.jdbc.sql("""
					UPDATE assignments SET status = 'RELEASED', ended_at = :at, end_reason = 'RELEASED_BY_STAFF',
					    version = version + 1
					WHERE id = :id""").param("at", Timestamp.from(NOW)).param("id", accepted.id()).update();
		}));
		locked.await();
		Future<?> withdrawal = this.threads.submit(() -> MarketScope.run(ETHIOPIA,
				() -> this.jobs.withdraw(this.account, accepted.id(), JobWithdrawalReasonCode.UNABLE_TO_ATTEND, null,
						"test-key-" + UuidV7.next(), "/api/v1/provider/jobs/test/withdrawal")));
		awaitWaitingForALock();
		proceed.countDown();

		assertThat(failure(releaser)).isNull();
		assertThat(failure(withdrawal)).isInstanceOf(AssignmentNotFoundException.class);
		AssignmentView released = get(accepted.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.RELEASED_BY_STAFF);
	}

	// ---- Helpers ----

	/**
	 * Runs {@code answer} while another transaction holds the assignment's offer-response timer row
	 * (as the timer runner does when it fires) and, once the answer waits for it, takes the staffing
	 * record and the assignment. An answer that took the staffing record first would deadlock with
	 * it (40P01), and one of the two would fail.
	 * @return the holding transaction, which must not fail; the answer must not fail either
	 */
	private Future<?> holdTimerThenRecord(UUID assignmentId, Runnable answer) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		Future<?> holder = this.threads.submit(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("SELECT id FROM shared_timer WHERE target_id = :id AND action = :action FOR UPDATE")
				.param("id", assignmentId)
				.param("action", AssignmentService.RESPONSE_ACTION)
				.query(UUID.class)
				.single();
			locked.countDown();
			await(proceed);
			this.jdbc.sql("SELECT id FROM assignment_staffing_records WHERE id = :id FOR UPDATE")
				.param("id", this.occurrence)
				.query(UUID.class)
				.single();
			this.jdbc.sql("SELECT id FROM assignments WHERE id = :id FOR UPDATE")
				.param("id", assignmentId)
				.query(UUID.class)
				.single();
		}));
		locked.await();
		Future<?> step = this.threads.submit(answer);
		awaitWaitingForALock();
		proceed.countDown();
		assertThat(failure(step)).as("the answer").isNull();
		return holder;
	}

	/** Waits until a transaction other than the holder waits for a row lock (at most 10 s). */
	private void awaitWaitingForALock() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			long waiting = this.jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError("Nothing waited for the held lock");
	}

	private AssignmentView create(AssignmentMode mode, NewAssignment.@Nullable RecordedAcceptance response) {
		long lockVersion = MarketScope.call(ETHIOPIA, () -> this.staffing.get(this.occurrence)).lockVersion();
		return MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(this.occurrence, lockVersion,
				this.occurrence, this.provider, mode, null, null, false, response), this.staff,
				"test-key-" + UuidV7.next(), "/api/v1/admin/occurrence-staffing/test/assignments"));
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

	private static @Nullable Throwable failure(Future<?> future) throws InterruptedException {
		try {
			future.get(60, TimeUnit.SECONDS);
			return null;
		}
		catch (ExecutionException ex) {
			return ex.getCause();
		}
		catch (TimeoutException ex) {
			throw new AssertionError("Still running after 60 s", ex);
		}
	}

}

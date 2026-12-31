package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.PASSING;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * The provider's requests against each other and against the attempt expiry timer: the provider's
 * lock serialises a provider's requests, and the timer, which runs while the timer engine holds its
 * row, gives way to a request that holds the provider's lock and waits for that row.
 */
@IntegrationTest
class QuizAttemptConcurrencyIntegrationTest {

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	ProviderTrainingLocks locks;

	TrainingFixtures fixtures;

	Provider provider;

	TransactionTemplate transactions;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
		this.provider = this.fixtures.provider();
		this.transactions = new TransactionTemplate(this.transactionManager);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void theExpiryTimerGivesWayToARequestHoldingTheProviderAndRetriesLater() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		Timer timer = this.fixtures.timersOf(attempt.attemptId()).getFirst();
		this.clock.fixAt(attempt.expiresAt());
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			// Holds the provider's lock as a request of the provider does, until released.
			Future<?> holder = pool.submit(() -> inEthiopia(() -> this.transactions.execute(status -> {
				this.locks.lock(this.provider.id());
				locked.countDown();
				await(release);
				return null;
			})));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

			Future<?> expiry = pool.submit(() -> {
				this.fixtures.fire(timer);
				return null;
			});

			// It fails at once instead of waiting for the provider's lock (which deadlocked with the
			// request's cancelling of this timer), so the timer engine retries it later.
			assertThatThrownBy(() -> expiry.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(CannotAcquireLockException.class);
			assertThat(this.fixtures.statusOf("training_quiz_attempts", attempt.attemptId())).isEqualTo("ISSUED");
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			pool.shutdownNow();
		}

		this.fixtures.fire(timer);
		assertThat(this.fixtures.statusOf("training_quiz_attempts", attempt.attemptId())).isEqualTo("EXPIRED");
	}

	@Test
	void answersReceivedJustBeforeTheExpiryAreGradedWhileTheTimerHoldsItsRow() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		Timer timer = this.fixtures.timersOf(attempt.attemptId()).getFirst();
		this.clock.fixAt(attempt.expiresAt().minusMillis(1));

		Race race = race(timer, () -> this.fixtures.submit(this.provider, attempt.attemptId(), PASSING));

		assertThat(race.handler()).isInstanceOf(CannotAcquireLockException.class);
		assertThat(race.request()).isInstanceOfSatisfying(MyQuizAttemptView.class, graded -> {
			assertThat(graded.status()).isEqualTo(QuizAttemptStatus.SUBMITTED);
			assertThat(graded.result().outcome()).isEqualTo(QuizOutcome.PASSED);
		});
		assertThat(this.fixtures.timersOf(attempt.attemptId()).getFirst().status()).isEqualTo(TimerStatus.CANCELLED);
	}

	@Test
	void theNextAttemptIsIssuedWhileTheTimerOfTheStaleOneHoldsItsRow() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView stale = this.fixtures.issue(this.provider, module.id(), 1);
		Timer timer = this.fixtures.timersOf(stale.attemptId()).getFirst();
		this.clock.fixAt(stale.expiresAt());

		Race race = race(timer, () -> this.fixtures.issue(this.provider, module.id(), 1));

		assertThat(race.handler()).isInstanceOf(CannotAcquireLockException.class);
		assertThat(race.request()).isInstanceOfSatisfying(MyQuizAttemptView.class,
				next -> assertThat(next.status()).isEqualTo(QuizAttemptStatus.ISSUED));
		assertThat(this.fixtures.statusOf("training_quiz_attempts", stale.attemptId())).isEqualTo("EXPIRED");
	}

	@Test
	void twoIssuesAtOnceGiveOneAttemptAndOneAttemptOpen() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		for (int round = 0; round < 5; round++) {
			Provider racer = this.fixtures.provider();
			CountDownLatch start = new CountDownLatch(1);
			ExecutorService pool = Executors.newFixedThreadPool(2);
			try {
				Callable<Object> issue = () -> {
					await(start);
					return outcome(() -> inEthiopia(() -> this.fixtures.my.issueAttempt(racer.account(), module.id(), 1,
							TrainingFixtures.idempotencyKey())));
				};
				Future<Object> first = pool.submit(issue);
				Future<Object> second = pool.submit(issue);
				start.countDown();
				List<Object> outcomes = new ArrayList<>(
						List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)));

				assertThat(outcomes).filteredOn(MyQuizAttemptView.class::isInstance).hasSize(1);
				assertThat(outcomes).filteredOn(QuizConflictException.class::isInstance)
					.singleElement()
					.satisfies(refusal -> assertThat(((QuizConflictException) refusal).kind())
						.isEqualTo(QuizConflictException.Kind.ATTEMPT_OPEN));
			}
			finally {
				pool.shutdownNow();
			}
		}
	}

	/** What the timer's handler and the provider's request ended with: a result or a throwable. */
	record Race(Object handler, Object request) {
	}

	/**
	 * Runs the expiry handler while holding its timer's row, as the timer engine does, against a
	 * request of the provider that takes the provider's lock and then waits for that row.
	 */
	private Race race(Timer timer, Callable<Object> request) throws Exception {
		CountDownLatch rowLocked = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<Object> handler = pool.submit(() -> outcome(() -> MarketScope.call(ETHIOPIA,
					() -> this.transactions.execute(status -> {
						this.jdbc.sql("select id from shared_timer where id = :id for update")
							.param("id", timer.id())
							.query(UUID.class)
							.single();
						rowLocked.countDown();
						await(go);
						handlerOf(timer).handle(timer);
						return "handled";
					}))));
			assertThat(rowLocked.await(30, TimeUnit.SECONDS)).isTrue();
			Future<Object> provider = pool.submit(() -> outcome(request));
			awaitALockWaiter();
			go.countDown();
			return new Race(handler.get(30, TimeUnit.SECONDS), provider.get(30, TimeUnit.SECONDS));
		}
		finally {
			go.countDown();
			pool.shutdownNow();
		}
	}

	private TimerHandler handlerOf(Timer timer) {
		return this.context.getBeansOfType(TimerHandler.class)
			.values()
			.stream()
			.filter(candidate -> candidate.action().equals(timer.action()))
			.findFirst()
			.orElseThrow();
	}

	/** Waits until the provider's request waits for the timer's row. */
	private void awaitALockWaiter() throws InterruptedException {
		for (int i = 0; i < 200; i++) {
			long waiting = this.jdbc
				.sql("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()")
				.query(Long.class)
				.single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("The provider's request never waited for the timer's row");
	}

	private static Object outcome(Callable<?> work) {
		try {
			return work.call();
		}
		catch (Throwable ex) {
			Throwable cause = ex;
			while (cause.getCause() != null && !(cause instanceof QuizConflictException)
					&& !(cause instanceof CannotAcquireLockException)) {
				cause = cause.getCause();
			}
			return cause;
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(60, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}

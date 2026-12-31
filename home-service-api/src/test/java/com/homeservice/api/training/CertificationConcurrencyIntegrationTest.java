package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.PASSING;
import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.eventually;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * The lock order of certification awards against other writers (CertificationAwards, "Lock order"):
 * training's lock, the award, the provider record's row, the market's AuditLog chain, the timers.
 * Each test runs two transactions that meet on a lock and requires both to commit; with the
 * opposite order PostgreSQL detects a deadlock and aborts one of them. All names are fake.
 */
@IntegrationTest
class CertificationConcurrencyIntegrationTest {

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	AuditLog audit;

	@Autowired
	ProviderTrainingLocks locks;

	TrainingFixtures fixtures;

	ExecutorService pool;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
		this.pool = Executors.newFixedThreadPool(2);
	}

	@AfterEach
	void tearDown() {
		this.pool.shutdownNow();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aRevocationAndAProviderChangeMeetingOnTheRecordBothCommit() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		CertificationAwardView levelOne = active(provider, "level-1");
		CountDownLatch rowLocked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);

		Future<String> providerChange = providerChange(provider, rowLocked, proceed);
		assertThat(rowLocked.await(30, TimeUnit.SECONDS)).isTrue();
		Future<String> revocation = this.pool.submit(() -> outcome(
				() -> inEthiopia(() -> this.fixtures.awards.revoke(levelOne.id(), "Test reason", STAFF)).status()));
		awaitLockWaiters();
		proceed.countDown();

		assertThat(providerChange.get(60, TimeUnit.SECONDS)).isEqualTo("OK committed");
		assertThat(revocation.get(60, TimeUnit.SECONDS)).isEqualTo("OK REVOKED");
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	@Test
	void anAwardOnASubmissionAndAProviderChangeMeetingOnTheRecordBothCommit() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView attempt = this.fixtures.issue(provider, module.id(), 1);
		CountDownLatch rowLocked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);

		Future<String> providerChange = providerChange(provider, rowLocked, proceed);
		assertThat(rowLocked.await(30, TimeUnit.SECONDS)).isTrue();
		Future<String> submission = this.pool
			.submit(() -> outcome(() -> this.fixtures.submit(provider, attempt.attemptId(), PASSING).status()));
		awaitLockWaiters();
		proceed.countDown();

		assertThat(providerChange.get(60, TimeUnit.SECONDS)).isEqualTo("OK committed");
		assertThat(submission.get(60, TimeUnit.SECONDS)).isEqualTo("OK SUBMITTED");
		assertThat(active(provider, "level-1")).isNotNull();
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	/**
	 * The path listener commits each provider before it takes the next one's lock: while it waits
	 * for a provider whose own request holds training's lock, the providers before it are awarded
	 * and committed, and that request can still append to the market's AuditLog chain.
	 */
	@Test
	void thePathListenerCommitsEachProviderBeforeTakingTheNextOnesLock() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider a = this.fixtures.provider();
		Provider b = this.fixtures.provider();
		Provider first = (a.id().compareTo(b.id()) < 0) ? a : b;
		Provider second = (first == a) ? b : a;
		this.fixtures.pass(first, module.id());
		this.fixtures.pass(second, module.id());
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		// As the second provider's own submission does: training's lock, then an AuditLog entry.
		Future<String> request = this.pool.submit(() -> outcome(() -> MarketScope.call(ETHIOPIA, () -> transactions.execute(status -> {
			this.locks.lock(second.id());
			locked.countDown();
			awaitLatch(proceed);
			this.audit.append(new AuditRecord(STAFF, "test.training.request", "test.provider", second.id().toString(),
					ETHIOPIA, Map.of()));
			return "committed";
		}))));
		try {
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

			this.fixtures.path(SKILL, level("level-1", null, module.id()));

			eventually(() -> !this.fixtures.awardsOf(first.id()).isEmpty());
			assertThat(this.fixtures.awardsOf(second.id())).isEmpty();
			proceed.countDown();
			assertThat(request.get(60, TimeUnit.SECONDS)).isEqualTo("OK committed");
		}
		finally {
			proceed.countDown();
		}
		eventually(() -> !this.fixtures.awardsOf(second.id()).isEmpty());
		assertThat(this.fixtures.levelOf(first.id(), SKILL)).isEqualTo("level-1");
		assertThat(this.fixtures.levelOf(second.id(), SKILL)).isEqualTo("level-1");
	}

	/**
	 * A revocation takes the provider's training lock first, so it never decides the level from
	 * awards that a concurrent award is about to change: it waits for that award to commit and
	 * then keeps the higher level the award made.
	 */
	@Test
	void aRevocationWaitsForAConcurrentAwardOfTheSameProvider() throws Exception {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		CertificationAwardView levelOne = active(provider, "level-1");
		MyQuizAttemptView attempt = this.fixtures.issue(provider, second.id(), 1);
		CountDownLatch awarded = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		// The level-2 award, held open before its commit.
		Future<String> submission = this.pool.submit(() -> outcome(() -> MarketScope.call(ETHIOPIA, () -> transactions.execute(status -> {
			MyQuizAttemptView passed = this.fixtures.my.submit(provider.account(), attempt.attemptId(), PASSING);
			awarded.countDown();
			awaitLatch(proceed);
			return passed.status();
		}))));
		try {
			assertThat(awarded.await(30, TimeUnit.SECONDS)).isTrue();
			Future<String> revocation = this.pool.submit(() -> outcome(
					() -> inEthiopia(() -> this.fixtures.awards.revoke(levelOne.id(), "Test reason", STAFF)).status()));
			awaitLockWaiters();
			proceed.countDown();

			assertThat(submission.get(60, TimeUnit.SECONDS)).isEqualTo("OK SUBMITTED");
			assertThat(revocation.get(60, TimeUnit.SECONDS)).isEqualTo("OK REVOKED");
		}
		finally {
			proceed.countDown();
		}
		assertThat(active(provider, "level-2")).isNotNull();
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-2");
	}

	/** As the provider module changes a record: its row first, then the market's AuditLog chain. */
	private Future<String> providerChange(Provider provider, CountDownLatch rowLocked, CountDownLatch proceed) {
		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		return this.pool.submit(() -> outcome(() -> MarketScope.call(ETHIOPIA, () -> transactions.execute(status -> {
			this.fixtures.jdbc.sql("select id from providers where id = :id for update")
				.param("id", provider.id())
				.query(UUID.class)
				.single();
			rowLocked.countDown();
			awaitLatch(proceed);
			this.audit.append(new AuditRecord(STAFF, "test.provider.changed", "test.provider", provider.id().toString(),
					ETHIOPIA, Map.of()));
			return "committed";
		}))));
	}

	private CertificationAwardView active(Provider provider, String levelCode) {
		return this.fixtures.awardsOf(provider.id())
			.stream()
			.filter(award -> award.levelCode().equals(levelCode) && award.status() == CertificationAwardStatus.ACTIVE)
			.findFirst()
			.orElseThrow();
	}

	/** Waits until a session of the test database waits for a lock (the second transaction). */
	private void awaitLockWaiters() throws InterruptedException {
		for (int i = 0; i < 300; i++) {
			long waiting = this.fixtures.jdbc
				.sql("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
						+ "and datname = current_database()")
				.query(Long.class)
				.single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("No transaction waited for a lock");
	}

	/** "OK " and the result, or "EX " and the exception chain, so that a deadlock shows. */
	private static String outcome(Callable<?> work) {
		try {
			return "OK " + work.call();
		}
		catch (Throwable ex) {
			StringBuilder chain = new StringBuilder("EX");
			for (Throwable cause = ex; cause != null; cause = (cause.getCause() == cause) ? null : cause.getCause()) {
				chain.append(' ').append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
			}
			return chain.toString();
		}
	}

	private static void awaitLatch(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}

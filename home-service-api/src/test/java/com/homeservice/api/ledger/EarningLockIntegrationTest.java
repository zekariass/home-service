package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerTestSupport.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * An earning's lock against a hold committed by another transaction: a transition that waited for
 * the earning's lock, and the release timer, see the hold once they hold the lock, so a held
 * earning is never released or put in a payout (ledger.yaml, HOLDS). Also the release timer's
 * retries before {@code availableAt}, and the timer brought back when a hold ends before it.
 * Earnings are append-only: each test uses fresh providers, and deletes its earnings' timers.
 */
@IntegrationTest
class EarningLockIntegrationTest {

	private static final Actor PAY_RULES = Actor.system("test-pay-rules");

	private static final Actor PAYOUT_BATCH = Actor.system("test-payout-batch");

	/** Saturday 12 January 2030, 10:00 UTC. */
	private static final Instant NOW = Instant.parse("2030-01-12T10:00:00Z");

	@Autowired
	EarningsService earnings;

	@Autowired
	EarningAdminService admin;

	@Autowired
	Timers timers;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	private final List<UUID> recorded = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void tearDown() {
		if (!this.recorded.isEmpty()) {
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (:ids)").param("ids", this.recorded).update();
		}
		this.clock.useSystemTime();
	}

	/**
	 * The payout batch (P1.F2) asks for an AVAILABLE earning while a staff member's transaction holds
	 * its lock and places a hold: once the staff transaction commits, the batch sees the hold and
	 * is refused.
	 */
	@Test
	void aPayoutWaitingForTheLockSeesAHoldCommittedMeanwhile() throws Exception {
		EarningView earning = release(recordDue());

		Throwable refused = whileAStaffHoldIsUncommitted(earning, () -> {
			CompletableFuture<EarningTransitionOutcome> payout = CompletableFuture.supplyAsync(
					() -> inEthiopia(() -> this.earnings.apply(earning.id(), EarningEvent.ADD_TO_PAYOUT, PAYOUT_BATCH,
							"test", null)));
			return payout;
		});

		assertThat(refused).isInstanceOf(TransitionRejectedException.class);
		assertThat(((TransitionRejectedException) refused).guard()).isEqualTo("not-held");
		EarningView after = current(earning);
		assertThat(after.status()).isEqualTo(EarningStatus.AVAILABLE);
		assertThat(after.onHold()).isTrue();
	}

	/** The same for a RELEASE through {@code apply} of a PENDING earning whose window has ended. */
	@Test
	void aReleaseWaitingForTheLockSeesAHoldCommittedMeanwhile() throws Exception {
		EarningView earning = recordDue();

		Throwable refused = whileAStaffHoldIsUncommitted(earning, () -> CompletableFuture.supplyAsync(
				() -> inEthiopia(() -> this.earnings.apply(earning.id(), EarningEvent.RELEASE, PAYOUT_BATCH, "test",
						null))));

		assertThat(refused).isInstanceOf(TransitionRejectedException.class);
		assertThat(((TransitionRejectedException) refused).guard()).isEqualTo("hold-period-elapsed-and-not-held");
		assertThat(current(earning).status()).isEqualTo(EarningStatus.PENDING);
	}

	/**
	 * The release timer never waits for the earning: while a staff transaction holds it, the timer
	 * is busy and retried; once the hold is committed, the timer sees it and leaves the earning
	 * PENDING; releasing the hold afterwards releases the earning.
	 */
	@Test
	void theReleaseTimerTryLocksTheEarningAndSeesTheCommittedHold() throws Exception {
		EarningView earning = recordDue();
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		CompletableFuture<Void> staff = staffHold(earning, held, commit);
		try {
			assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
			// Under the staff transaction's lock: busy at once, never waiting for the lock.
			CompletableFuture<Void> timer = CompletableFuture.runAsync(() -> fireReleaseTimer(earning));
			assertThatExceptionOfType(ExecutionException.class).isThrownBy(() -> timer.get(5, TimeUnit.SECONDS))
				.withCauseInstanceOf(EarningReleaseBusyException.class);
		}
		finally {
			commit.countDown();
		}
		staff.get(10, TimeUnit.SECONDS);

		fireReleaseTimer(earning);
		assertThat(current(earning).status()).isEqualTo(EarningStatus.PENDING);
		assertThat(current(earning).onHold()).isTrue();

		EarningView held2 = current(earning);
		inEthiopia(() -> this.admin.releaseHold(earning.id(), held2.version(), "Test dispute settled", UuidV7.next()));
		assertThat(current(earning).status()).isEqualTo(EarningStatus.AVAILABLE);
	}

	/**
	 * A release timer fired before {@code availableAt} (clock skew) is retried, held or not, so the
	 * earning still has its release when the hold ends before {@code availableAt}.
	 */
	@Test
	void aReleaseTimerFiredEarlyIsRetriedEvenWhileTheEarningIsHeld() {
		EarningView earning = recordNow();
		cancelReleaseTimer(earning);
		inEthiopia(() -> this.admin.hold(earning.id(), earning.version(), "Test dispute", UuidV7.next()));

		assertThatExceptionOfType(EarningReleaseBusyException.class).isThrownBy(() -> fireReleaseTimer(earning));
		assertThat(current(earning).status()).isEqualTo(EarningStatus.PENDING);
	}

	/**
	 * A hold released before {@code availableAt} while the release timer is DEAD (it failed on every
	 * attempt) brings the timer back, and it releases the earning when the window ends.
	 */
	@Test
	void aHoldReleasedBeforeTheWindowEndsBringsBackADeadReleaseTimer() {
		EarningView earning = recordNow();
		EarningView held = inEthiopia(
				() -> this.admin.hold(earning.id(), earning.version(), "Test dispute", UuidV7.next())).earning();
		this.jdbc.sql("UPDATE shared_timer SET status = 'DEAD' WHERE target_id = :id AND action = :action")
			.param("id", earning.id())
			.param("action", EarningsService.RELEASE_ACTION)
			.update();
		assertThat(releaseTimer(earning).status()).isEqualTo(TimerStatus.DEAD);

		inEthiopia(() -> this.admin.releaseHold(earning.id(), held.version(), "Test dispute settled", UuidV7.next()));

		Timer timer = releaseTimer(earning);
		assertThat(timer.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(timer.dueAt()).isEqualTo(earning.availableAt());
		assertThat(current(earning).status()).isEqualTo(EarningStatus.PENDING);
		this.clock.fixAt(earning.availableAt());
		await().atMost(Duration.ofSeconds(30)).until(() -> current(earning).status() == EarningStatus.AVAILABLE);
	}

	// --- Helpers ---

	/**
	 * Runs {@code contender} while another transaction has placed a staff hold on the earning and
	 * not committed it; commits the hold once the contender waits for the earning's lock.
	 * @return what the contender threw
	 */
	private Throwable whileAStaffHoldIsUncommitted(EarningView earning,
			Supplier<CompletableFuture<EarningTransitionOutcome>> contender) throws Exception {
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		CompletableFuture<Void> staff = staffHold(earning, held, commit);
		CompletableFuture<EarningTransitionOutcome> waiting;
		try {
			assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
			waiting = contender.get();
			// The contender waits for the staff transaction's lock on the earning.
			await().atMost(Duration.ofSeconds(10)).until(() -> waitersOnEarnings() > 0);
		}
		finally {
			commit.countDown();
		}
		staff.get(10, TimeUnit.SECONDS);
		ExecutionException failure = org.assertj.core.api.Assertions
			.catchThrowableOfType(ExecutionException.class, () -> waiting.get(10, TimeUnit.SECONDS));
		assertThat(failure).as("the contender was refused").isNotNull();
		return failure.getCause();
	}

	/** A staff hold placed in a transaction that commits only when {@code commit} is counted down. */
	private CompletableFuture<Void> staffHold(EarningView earning, CountDownLatch held, CountDownLatch commit) {
		return CompletableFuture.runAsync(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			this.admin.hold(earning.id(), earning.version(), "Test dispute", UuidV7.next());
			held.countDown();
			try {
				assertThat(commit.await(20, TimeUnit.SECONDS)).isTrue();
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return null;
		}));
	}

	/** Backends waiting for a lock in a statement on the earnings table. */
	private long waitersOnEarnings() {
		return this.jdbc.sql("""
				select count(*) from pg_stat_activity
				where wait_event_type = 'Lock' and query like '%from ledger_earnings le%'
				  and cardinality(pg_blocking_pids(pid)) > 0""").query(Long.class).single();
	}

	/** The release timer's work, as its handler runs it: in the market, in a transaction. */
	private void fireReleaseTimer(EarningView earning) {
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			this.earnings.releaseOnTimer(earning.id());
			return null;
		});
	}

	/** An earning completed four days ago, so its window has ended; its timer cancelled, so only the test moves it. */
	private EarningView recordDue() {
		EarningView earning = record(NOW.minus(Duration.ofDays(4)));
		cancelReleaseTimer(earning);
		return earning;
	}

	/** An earning completed now, with its release timer scheduled for the end of its window. */
	private EarningView recordNow() {
		return record(NOW);
	}

	private EarningView record(Instant completedAt) {
		EarningView earning = inEthiopia(() -> this.earnings.recordEarning(new NewEarning("test:" + UuidV7.next(),
				UuidV7.next(), LedgerReference.of("assignment.assignment", UuidV7.next()), "pay-rule-v1",
				Money.of("100.00", "ETB"), completedAt), PAY_RULES, "test"));
		this.recorded.add(earning.id());
		return earning;
	}

	private EarningView release(EarningView earning) {
		EarningView released = inEthiopia(
				() -> this.earnings.apply(earning.id(), EarningEvent.RELEASE, PAYOUT_BATCH, "test", null)).earning();
		assertThat(released.status()).isEqualTo(EarningStatus.AVAILABLE);
		return released;
	}

	private void cancelReleaseTimer(EarningView earning) {
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.timers.cancel(TimerTarget.of(EarningTransitions.RECORD_TYPE, earning.id()),
						EarningsService.RELEASE_ACTION));
	}

	private Timer releaseTimer(EarningView earning) {
		return inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(EarningTransitions.RECORD_TYPE, earning.id())))
			.stream()
			.filter(timer -> timer.action().equals(EarningsService.RELEASE_ACTION))
			.findFirst()
			.orElseThrow();
	}

	private EarningView current(EarningView earning) {
		return inEthiopia(() -> this.earnings.getEarning(earning.id()));
	}

	private static <T> T inEthiopia(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

}

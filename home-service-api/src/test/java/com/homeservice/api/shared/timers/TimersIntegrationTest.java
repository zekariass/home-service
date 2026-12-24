package com.homeservice.api.shared.timers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;
import com.homeservice.api.shared.work.RetryPolicy;
import com.homeservice.api.shared.work.SqlTimestamps;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Durable, cluster-safe timers (Design §15.8). Each test runs its own scheduler instances (as
 * separate API instances would) against the shared test database, with handlers for actions only
 * that test uses, so the application's own scheduler never takes its timers.
 * <p>
 * The mechanics tests use platform-wide timers ({@link Timers#platformWide()}), which need no
 * market scope; the market tests use the market view, {@code marketTimers}.
 */
@IntegrationTest
class TimersIntegrationTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	private static final RetryPolicy FAST_RETRIES = new RetryPolicy(3, Duration.ZERO, Duration.ZERO, 1.0);

	@Autowired
	Timers marketTimers;

	private Timers timers;

	@Autowired
	DurableWorkQueue<Timer> timerQueue;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	@Autowired
	MeterRegistry meterRegistry;

	private final List<TimerScheduler> schedulers = new ArrayList<>();

	private final String action = "test.timers." + UUID.randomUUID();

	private final Map<UUID, AtomicInteger> firings = new ConcurrentHashMap<>();

	@BeforeEach
	void usePlatformWideTimers() {
		timers = marketTimers.platformWide();
	}

	@AfterEach
	void stopSchedulers() {
		schedulers.forEach(TimerScheduler::stop);
	}

	@Test
	void dueTimerFiresOnceAndIsMarkedFired() {
		UUID id = timers.schedule(request(clock.instant()).withPayload(Map.of("reminder", "1"))).id();
		List<Timer> handled = new CopyOnWriteArrayList<>();
		scheduler("instance-a", defaultRetries(), handled::add).start();

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(status(id)).isEqualTo(TimerStatus.FIRED));
		assertThat(handled).singleElement().satisfies(timer -> {
			assertThat(timer.id()).isEqualTo(id);
			assertThat(timer.payload()).containsEntry("reminder", "1");
		});
		Timer fired = timers.find(id).orElseThrow();
		assertThat(fired.attempts()).isEqualTo(1);
		assertThat(fired.firedAt()).isNotNull();
	}

	@Test
	void handlerRunsInTheMarketTheTimerWasScheduledIn() {
		UUID market = UuidV7.next();
		UUID scoped = MarketScope.call(market, () -> marketTimers.schedule(request(clock.instant())).id());
		UUID platformWide = timers.schedule(request(clock.instant())).id();
		Map<UUID, Optional<UUID>> marketAtFiring = new ConcurrentHashMap<>();
		Map<UUID, Boolean> transactionActive = new ConcurrentHashMap<>();
		TimerScheduler scheduler = scheduler("instance-a", defaultRetries(), timer -> {
			marketAtFiring.put(timer.id(), MarketScope.current());
			transactionActive.put(timer.id(), TransactionSynchronizationManager.isActualTransactionActive());
		});

		scheduler.fireDueTimers();

		assertThat(MarketScope.call(market, () -> marketTimers.find(scoped)).orElseThrow().marketId()).isEqualTo(market);
		assertThat(timers.find(platformWide).orElseThrow().marketId()).isNull();
		assertThat(marketAtFiring).containsEntry(scoped, Optional.of(market))
			.containsEntry(platformWide, Optional.empty());
		assertThat(transactionActive).containsEntry(scoped, true);
	}

	@Test
	void timerDoesNotFireBeforeItIsDue() {
		UUID id = timers.schedule(request(clock.instant().plus(Duration.ofHours(1)))).id();
		TimerScheduler scheduler = scheduler("instance-a", defaultRetries(), this::count);

		assertThat(scheduler.fireDueTimers()).isZero();
		assertThat(status(id)).isEqualTo(TimerStatus.SCHEDULED);
	}

	@Test
	void timerFiresOnceWithTwoInstancesRunning() {
		int count = 60;
		List<UUID> ids = scheduleDueTimers(count);
		Consumer<Timer> slowHandler = timer -> {
			count(timer);
			pause(5);
		};
		scheduler("instance-a", defaultRetries(), slowHandler, 1).start();
		scheduler("instance-b", defaultRetries(), slowHandler, 1).start();

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(countInStatus(ids, TimerStatus.FIRED)).isEqualTo(count));
		assertThat(firings).hasSize(count);
		assertThat(firings.values()).allSatisfy(firing -> assertThat(firing).hasValue(1));
	}

	@Test
	void restartingMidwayLosesNoTimerAndFiresNoneTwice() {
		int count = 20;
		List<UUID> ids = scheduleDueTimers(count);
		Consumer<Timer> slowHandler = timer -> {
			count(timer);
			pause(50);
		};
		TimerScheduler beforeRestart = scheduler("instance-a", defaultRetries(), slowHandler, 5);
		beforeRestart.start();
		await().atMost(TIMEOUT).until(() -> firings.size() >= 3);

		beforeRestart.stop();

		int firedBeforeRestart = countInStatus(ids, TimerStatus.FIRED);
		assertThat(firedBeforeRestart).as("stopped midway").isLessThan(count);
		assertThat(lockedTimers(ids)).as("claims are released on shutdown").isZero();

		scheduler("instance-a-restarted", defaultRetries(), slowHandler, 5).start();

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(countInStatus(ids, TimerStatus.FIRED)).isEqualTo(count));
		assertThat(firings).hasSize(count);
		assertThat(firings.values()).allSatisfy(firing -> assertThat(firing).hasValue(1));
	}

	@Test
	void aClaimNeverTakesMoreThanTheBatch() {
		List<UUID> ids = scheduleDueTimers(40);
		String workerId = QueueWorker.newWorkerId("instance-a");

		List<UUID> claimed = ids(timerQueue.claim(workerId, Set.of(action), 5, Duration.ofMinutes(1)));

		assertThat(claimed).hasSize(5).isSubsetOf(ids);
		assertThat(jdbc.sql("SELECT count(*) FROM shared_timer WHERE locked_by = :worker")
			.param("worker", workerId)
			.query(Integer.class)
			.single()).isEqualTo(5);
		assertThat(timerQueue.release(workerId)).isEqualTo(5);
	}

	@Test
	void concurrentClaimsAreDisjointAndDoNotWaitForEachOther() throws Exception {
		List<UUID> ids = scheduleDueTimers(10);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch finish = new CountDownLatch(1);
		List<UUID> heldByOther = new CopyOnWriteArrayList<>();
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			// Another instance's claim, caught with its transaction still open: it holds row locks on
			// the five oldest due timers.
			Future<?> otherClaim = pool.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					heldByOther.addAll(jdbc.sql("""
							SELECT id FROM shared_timer WHERE action = :action AND status = 'SCHEDULED'
							ORDER BY next_attempt_at LIMIT 5 FOR UPDATE
							""").param("action", action).query(UUID.class).list());
					locked.countDown();
					waitFor(finish);
				}));
			assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

			// This claim must skip the locked rows, not wait for them.
			List<UUID> claimed = ids(assertTimeoutPreemptively(Duration.ofSeconds(5),
					() -> timerQueue.claim(QueueWorker.newWorkerId("instance-b"), Set.of(action), 10,
							Duration.ofMinutes(1))));

			assertThat(heldByOther).hasSize(5);
			assertThat(claimed).hasSize(5).doesNotContainAnyElementsOf(heldByOther);
			assertThat(ids).containsAll(claimed);
			finish.countDown();
			otherClaim.get(20, TimeUnit.SECONDS);
		}
		finally {
			finish.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void handlerOutlivingItsLeaseIsNeverTakenOverAndItsExecutionTimeoutRollsItBack() throws Exception {
		UUID id = timers.schedule(request(clock.instant())).id();
		TimerTarget followUp = TimerTarget.of("test.follow-up", UUID.randomUUID());
		CountDownLatch handlerStarted = new CountDownLatch(1);
		CountDownLatch releaseHandler = new CountDownLatch(1);
		AtomicInteger invocations = new AtomicInteger();
		Consumer<Timer> work = timer -> {
			if (invocations.incrementAndGet() == 1) {
				// A slow outside call: the transaction timeout cannot interrupt it.
				handlerStarted.countDown();
				waitFor(releaseHandler);
			}
			// The handler's database effect: it may commit only with the attempt that fires the timer.
			timers.schedule(TimerRequest.of(followUp, action, clock.instant().plus(Duration.ofDays(1))));
		};
		Duration lease = Duration.ofSeconds(2);
		Duration executionTimeout = Duration.ofSeconds(1);
		TimerScheduler first = new TimerScheduler(timerQueue, List.of(handler(action, work)),
				settings("instance-a", defaultRetries(), 1, lease, executionTimeout), false);
		TimerScheduler second = new TimerScheduler(timerQueue, List.of(handler(action, work)),
				settings("instance-b", defaultRetries(), 1, lease, executionTimeout), false);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<Integer> firstRun = pool.submit(first::fireDueTimers);
			assertThat(handlerStarted.await(20, TimeUnit.SECONDS)).isTrue();
			await().atMost(TIMEOUT).until(() -> !leaseUntil(id).isAfter(clock.instant()));

			// The lease has run out, but the running handler's transaction still holds the row: the
			// second instance neither waits for it nor takes it over.
			int claimedBySecond = assertTimeoutPreemptively(Duration.ofSeconds(5), second::fireDueTimers);
			assertThat(claimedBySecond).isZero();

			releaseHandler.countDown();
			firstRun.get(30, TimeUnit.SECONDS);
		}
		finally {
			releaseHandler.countDown();
			pool.shutdownNow();
		}

		// The handler's first statement after its execution timeout failed, so the attempt was
		// rolled back and a retry scheduled; nothing it did was committed.
		Timer retried = timers.find(id).orElseThrow();
		assertThat(retried.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(retried.attempts()).isEqualTo(1);
		assertThat(retried.lastError()).containsIgnoringCase("timed out");
		assertThat(timers.findByTarget(followUp)).as("the timed-out attempt was rolled back").isEmpty();

		// Once the backoff has passed, the retry fires it, once.
		jdbc.sql("UPDATE shared_timer SET next_attempt_at = :now WHERE id = :id")
			.param("now", SqlTimestamps.timestamp(clock.instant()))
			.param("id", id)
			.update();
		assertThat(second.fireDueTimers()).isEqualTo(1);
		assertThat(status(id)).isEqualTo(TimerStatus.FIRED);
		assertThat(timers.findByTarget(followUp)).as("the handler's effect committed once").hasSize(1);
		assertThat(invocations).hasValue(2);
	}

	@Test
	void staleClaimTakenOverByAnotherInstanceIsSkippedWhenTheFirstOneCatchesUp() {
		UUID id = timers.schedule(request(clock.instant())).id();
		String stalledWorker = QueueWorker.newWorkerId("instance-a");
		// Instance A claims and then stalls (a long GC pause) before executing; its lease runs out.
		List<DurableWorkQueue.Claim> stalledClaim = timerQueue.claim(stalledWorker, Set.of(action), 1,
				Duration.ofSeconds(1));
		assertThat(ids(stalledClaim)).containsExactly(id);
		await().atMost(TIMEOUT).until(() -> !leaseUntil(id).isAfter(clock.instant()));

		TimerScheduler second = scheduler("instance-b", defaultRetries(), this::count);
		assertThat(second.fireDueTimers()).isEqualTo(1);
		assertThat(status(id)).isEqualTo(TimerStatus.FIRED);

		// A wakes up and executes what it claimed: it must see the timer fired and skip it.
		DurableWorkQueue.Outcome late = timerQueue.execute(stalledClaim.getFirst(), this::count, defaultRetries(),
				Duration.ofSeconds(30));

		assertThat(late).isEqualTo(DurableWorkQueue.Outcome.SKIPPED);
		assertThat(firings.get(id)).hasValue(1);
	}

	@Test
	void deadTimersAreCountedByAGauge() {
		UUID id = timers.schedule(request(clock.instant())).id();
		TimerScheduler scheduler = scheduler("instance-a", FAST_RETRIES, timer -> {
			throw new IllegalStateException("simulated handler failure");
		});
		for (int attempt = 0; attempt < FAST_RETRIES.maxAttempts(); attempt++) {
			scheduler.fireDueTimers();
		}

		assertThat(status(id)).isEqualTo(TimerStatus.DEAD);
		assertThat(meterRegistry.get("homeservice.timers.dead").gauge().value()).isGreaterThanOrEqualTo(1.0);
	}

	@Test
	void timerClaimedByACrashedInstanceFiresAfterItsLeaseRunsOut() {
		UUID abandoned = timers.schedule(request(clock.instant())).id();
		UUID stillLeased = timers.schedule(request(clock.instant())).id();
		Instant now = clock.instant();
		lease(abandoned, "crashed-instance", now.minusSeconds(1));
		lease(stillLeased, "live-instance", now.plus(Duration.ofHours(1)));
		TimerScheduler scheduler = scheduler("instance-a", defaultRetries(), this::count);

		scheduler.fireDueTimers();

		assertThat(status(abandoned)).isEqualTo(TimerStatus.FIRED);
		assertThat(status(stillLeased)).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(firings.keySet()).containsExactly(abandoned);
	}

	@Test
	void failingHandlerIsRetriedThenMarkedDeadAndItsChangesRolledBack() {
		UUID id = timers.schedule(request(clock.instant())).id();
		TimerTarget followUpTarget = TimerTarget.of("test.follow-up", UUID.randomUUID());
		TimerScheduler scheduler = scheduler("instance-a", FAST_RETRIES, timer -> {
			count(timer);
			// A change the handler makes before failing must be rolled back with it.
			timers.schedule(TimerRequest.of(followUpTarget, action, clock.instant().plus(Duration.ofDays(1))));
			throw new IllegalStateException("simulated handler failure");
		});

		for (int attempt = 0; attempt < FAST_RETRIES.maxAttempts(); attempt++) {
			scheduler.fireDueTimers();
		}

		Timer dead = timers.find(id).orElseThrow();
		assertThat(dead.status()).isEqualTo(TimerStatus.DEAD);
		assertThat(dead.attempts()).isEqualTo(3);
		assertThat(dead.lastError()).contains("simulated handler failure");
		assertThat(firings.get(id)).hasValue(3);
		assertThat(timers.findByTarget(followUpTarget)).isEmpty();
		assertThat(scheduler.fireDueTimers()).as("a dead timer is not retried").isZero();
	}

	@Test
	void failedTimerWaitsForItsBackoffThenFires() {
		UUID id = timers.schedule(request(clock.instant())).id();
		AtomicInteger calls = new AtomicInteger();
		RetryPolicy hourlyRetries = new RetryPolicy(5, Duration.ofHours(1), Duration.ofHours(1), 1.0);
		TimerScheduler scheduler = scheduler("instance-a", hourlyRetries, timer -> {
			if (calls.incrementAndGet() == 1) {
				throw new IllegalStateException("simulated transient failure");
			}
		});

		scheduler.fireDueTimers();
		Timer failed = timers.find(id).orElseThrow();
		assertThat(failed.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(failed.attempts()).isEqualTo(1);
		assertThat(failed.nextAttemptAt()).isAfter(clock.instant().plus(Duration.ofMinutes(59)));
		assertThat(scheduler.fireDueTimers()).as("waits for the backoff").isZero();

		// Let the backoff pass.
		jdbc.sql("UPDATE shared_timer SET next_attempt_at = :now WHERE id = :id")
			.param("now", SqlTimestamps.timestamp(clock.instant()))
			.param("id", id)
			.update();
		scheduler.fireDueTimers();

		Timer fired = timers.find(id).orElseThrow();
		assertThat(fired.status()).isEqualTo(TimerStatus.FIRED);
		assertThat(fired.attempts()).isEqualTo(2);
		assertThat(fired.lastError()).isNull();
	}

	@Test
	void cancelledTimerNeverFires() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		UUID single = timers.schedule(request(clock.instant())).id();
		UUID byTarget = timers.schedule(TimerRequest.of(target, action, clock.instant())).id();
		TimerScheduler scheduler = scheduler("instance-a", defaultRetries(), this::count);

		assertThat(timers.cancel(single)).isTrue();
		assertThat(timers.cancel(target, action)).isEqualTo(1);
		assertThat(scheduler.fireDueTimers()).isZero();

		assertThat(status(single)).isEqualTo(TimerStatus.CANCELLED);
		assertThat(status(byTarget)).isEqualTo(TimerStatus.CANCELLED);
		assertThat(timers.find(single).orElseThrow().cancelledAt()).isNotNull();
		assertThat(timers.cancel(single)).as("already cancelled").isFalse();
		assertThat(firings).isEmpty();
	}

	@Test
	void firedTimerCannotBeCancelled() {
		UUID id = timers.schedule(request(clock.instant())).id();
		scheduler("instance-a", defaultRetries(), this::count).fireDueTimers();

		assertThat(timers.cancel(id)).isFalse();
		assertThat(status(id)).isEqualTo(TimerStatus.FIRED);
	}

	@Test
	void schedulingWithTheSameIdempotencyKeyCreatesOneTimer() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		String key = action + ":" + target.id() + ":reminder-1";
		Instant due = clock.instant().plus(Duration.ofDays(3));

		Timer first = timers.schedule(TimerRequest.of(target, action, due).withIdempotencyKey(key));
		Timer second = timers.schedule(TimerRequest.of(target, action, due).withIdempotencyKey(key));

		assertThat(second.id()).isEqualTo(first.id());
		assertThat(second.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(timers.findByTarget(target)).hasSize(1);
	}

	@Test
	void repeatingAKeyReturnsTheTimerInItsCurrentStatus() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		Instant due = clock.instant().plus(Duration.ofDays(3));
		TimerRequest request = TimerRequest.of(target, action, due).withIdempotencyKey(action + ":" + target.id());
		Timer scheduled = timers.schedule(request);
		timers.cancel(scheduled.id());

		Timer repeated = timers.schedule(request);

		assertThat(repeated.id()).isEqualTo(scheduled.id());
		assertThat(repeated.status()).as("the caller can see it is not live").isEqualTo(TimerStatus.CANCELLED);
	}

	@Test
	void reusingAKeyForAnotherTimerIsRejected() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		Instant due = clock.instant().plus(Duration.ofDays(3));
		String key = action + ":" + target.id();
		Timer existing = timers.schedule(TimerRequest.of(target, action, due).withIdempotencyKey(key));

		assertThatExceptionOfType(TimerKeyConflictException.class)
			.isThrownBy(() -> timers.schedule(TimerRequest.of(target, action, due.plusSeconds(60)).withIdempotencyKey(key)))
			.satisfies(conflict -> assertThat(conflict.existing().id()).isEqualTo(existing.id()));
		assertThatExceptionOfType(TimerKeyConflictException.class).isThrownBy(() -> timers
			.schedule(TimerRequest.of(TimerTarget.of("test.invoice", UUID.randomUUID()), action, due).withIdempotencyKey(key)));
		assertThatExceptionOfType(TimerKeyConflictException.class).isThrownBy(
				() -> timers.schedule(TimerRequest.of(target, action + ".other", due).withIdempotencyKey(key)));
		assertThat(timers.find(existing.id()).orElseThrow().dueAt()).isEqualTo(existing.dueAt());
	}

	@Test
	void cancelledTimerCanBeRescheduledAndThenFires() {
		// The invoice is paid (reminder cancelled), then the payment is reversed (reminder back).
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		Timer reminder = timers.schedule(TimerRequest.of(target, action, clock.instant().plus(Duration.ofDays(3)))
			.withIdempotencyKey(action + ":" + target.id()));
		timers.cancel(reminder.id());
		TimerScheduler scheduler = scheduler("instance-a", defaultRetries(), this::count);

		Timer rescheduled = timers.reschedule(reminder.id(), clock.instant());

		assertThat(rescheduled.id()).isEqualTo(reminder.id());
		assertThat(rescheduled.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(rescheduled.cancelledAt()).isNull();
		scheduler.fireDueTimers();
		assertThat(status(reminder.id())).isEqualTo(TimerStatus.FIRED);
		assertThat(firings.get(reminder.id())).hasValue(1);
	}

	@Test
	void firedTimerCannotBeRescheduled() {
		UUID id = timers.schedule(request(clock.instant())).id();
		scheduler("instance-a", defaultRetries(), this::count).fireDueTimers();

		assertThatIllegalStateException().isThrownBy(() -> timers.reschedule(id, clock.instant().plusSeconds(60)));
		assertThat(status(id)).isEqualTo(TimerStatus.FIRED);
		assertThat(firings.get(id)).hasValue(1);
	}

	@Test
	void timerScheduledInARolledBackTransactionDoesNotExist() {
		TimerTarget target = TimerTarget.of("test.offer", UUID.randomUUID());

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			timers.schedule(TimerRequest.of(target, action, clock.instant()));
			status.setRollbackOnly();
		});

		assertThat(timers.findByTarget(target)).isEmpty();
	}

	@Test
	void listsTimersByTargetAndDueTimers() {
		TimerTarget target = TimerTarget.of("test.offer", UUID.randomUUID());
		Instant now = clock.instant();
		UUID later = timers.schedule(TimerRequest.of(target, action, now.plus(Duration.ofHours(2)))).id();
		UUID sooner = timers.schedule(TimerRequest.of(target, action, now.minus(Duration.ofMinutes(5)))).id();

		assertThat(timers.findByTarget(target)).extracting(Timer::id).containsExactly(sooner, later);
		assertThat(timers.findDue(now, 1000)).extracting(Timer::id).contains(sooner).doesNotContain(later);
		assertThat(timers.findDue(now.plus(Duration.ofHours(3)), 1000)).extracting(Timer::id)
			.contains(sooner, later);
	}

	@Test
	void rejectsOversizedPayloads() {
		Map<String, String> oversized = Map.of("blob", "x".repeat(5000));

		assertThatIllegalArgumentException().isThrownBy(() -> timers.schedule(request(clock.instant())
			.withPayload(oversized)));
	}

	@Test
	void twoHandlersForOneActionAreRejected() {
		TimerHandler first = handler("test.duplicate", timer -> {
		});
		TimerHandler second = handler("test.duplicate", timer -> {
		});

		assertThatIllegalStateException()
			.isThrownBy(() -> new TimerScheduler(timerQueue, List.of(first, second), settings("x", defaultRetries(), 1),
					false));
	}

	@Test
	void theMarketViewRequiresAMarketScope() {
		TimerTarget target = TimerTarget.of("test.offer", UUID.randomUUID());

		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.schedule(request(clock.instant())));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.find(UUID.randomUUID()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.findByTarget(target));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.findDue(clock.instant(), 10));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.cancel(UUID.randomUUID()));
		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> marketTimers.cancel(target, action));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> marketTimers.reschedule(UUID.randomUUID(), clock.instant()));
		assertThat(timers.findByTarget(target)).as("nothing was stored as platform-wide").isEmpty();
	}

	@Test
	void aMarketCannotSeeOrChangeAnotherMarketsTimers() {
		UUID marketA = UuidV7.next();
		UUID marketB = UuidV7.next();
		TimerTarget target = TimerTarget.of("test.offer", UUID.randomUUID());
		Instant due = clock.instant().minusSeconds(1);
		Timer timerOfA = MarketScope.call(marketA, () -> marketTimers.schedule(TimerRequest.of(target, action, due)));

		MarketScope.run(marketB, () -> {
			assertThat(marketTimers.find(timerOfA.id())).isEmpty();
			assertThat(marketTimers.findByTarget(target)).isEmpty();
			assertThat(marketTimers.findDue(clock.instant(), 10_000)).extracting(Timer::id).doesNotContain(timerOfA.id());
			assertThat(marketTimers.cancel(timerOfA.id())).isFalse();
			assertThat(marketTimers.cancel(target, action)).isZero();
			assertThatIllegalArgumentException().isThrownBy(() -> marketTimers.reschedule(timerOfA.id(), due));
		});
		assertThat(timers.find(timerOfA.id())).as("the platform-wide view sees no market timers").isEmpty();
		assertThat(timers.cancel(target, action)).isZero();

		MarketScope.run(marketA, () -> {
			assertThat(marketTimers.find(timerOfA.id())).map(Timer::status).contains(TimerStatus.SCHEDULED);
			assertThat(marketTimers.findByTarget(target)).extracting(Timer::id).containsExactly(timerOfA.id());
			assertThat(marketTimers.findDue(clock.instant(), 10_000)).extracting(Timer::id).contains(timerOfA.id());
		});
	}

	@Test
	void theMarketViewSeesNoPlatformWideTimers() {
		TimerTarget target = TimerTarget.of("test.platform-job", UUID.randomUUID());
		Timer platformTimer = timers.schedule(TimerRequest.of(target, action, clock.instant().plusSeconds(60)));

		MarketScope.run(UuidV7.next(), () -> {
			assertThat(marketTimers.find(platformTimer.id())).isEmpty();
			assertThat(marketTimers.cancel(platformTimer.id())).isFalse();
			// The platform-wide view works inside a market scope too, and only on platform-wide timers.
			assertThat(marketTimers.platformWide().find(platformTimer.id())).isPresent();
		});
		assertThat(status(platformTimer.id())).isEqualTo(TimerStatus.SCHEDULED);
	}

	@Test
	void aKeyUsedInAnotherMarketIsAConflict() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		Instant due = clock.instant().plus(Duration.ofDays(3));
		TimerRequest request = TimerRequest.of(target, action, due).withIdempotencyKey(action + ":" + target.id());
		MarketScope.call(UuidV7.next(), () -> marketTimers.schedule(request));

		assertThatExceptionOfType(TimerKeyConflictException.class)
			.isThrownBy(() -> MarketScope.call(UuidV7.next(), () -> marketTimers.schedule(request)));
		assertThatExceptionOfType(TimerKeyConflictException.class).isThrownBy(() -> timers.schedule(request));
	}

	@Test
	void overdueTimersAreReportedByALagGauge() {
		// No scheduler handles this test's action, so the timer stays an hour overdue.
		timers.schedule(request(clock.instant().minus(Duration.ofHours(1))));

		assertThat(meterRegistry.get("homeservice.timers.lag").gauge().value()).isGreaterThanOrEqualTo(3500.0);
	}

	private TimerRequest request(Instant dueAt) {
		return TimerRequest.of(TimerTarget.of("test.record", UUID.randomUUID()), action, dueAt);
	}

	private List<UUID> scheduleDueTimers(int count) {
		List<UUID> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			ids.add(timers.schedule(request(clock.instant())).id());
		}
		return ids;
	}

	private TimerScheduler scheduler(String name, RetryPolicy retryPolicy, Consumer<Timer> work) {
		return scheduler(name, retryPolicy, work, 10);
	}

	private TimerScheduler scheduler(String name, RetryPolicy retryPolicy, Consumer<Timer> work, int batchSize) {
		TimerScheduler scheduler = new TimerScheduler(timerQueue, List.of(handler(action, work)),
				settings(name, retryPolicy, batchSize), false);
		schedulers.add(scheduler);
		return scheduler;
	}

	private static QueueWorker.Settings settings(String name, RetryPolicy retryPolicy, int batchSize) {
		return settings(name, retryPolicy, batchSize, Duration.ofMinutes(1), Duration.ofSeconds(30));
	}

	private static QueueWorker.Settings settings(String name, RetryPolicy retryPolicy, int batchSize, Duration lease,
			Duration executionTimeout) {
		return new QueueWorker.Settings(QueueWorker.newWorkerId(name), Duration.ofMillis(20), batchSize, lease,
				executionTimeout, retryPolicy, Duration.ofSeconds(10));
	}

	private static RetryPolicy defaultRetries() {
		return new RetryPolicy(3, Duration.ofMinutes(1), Duration.ofMinutes(1), 1.0);
	}

	private static TimerHandler handler(String action, Consumer<Timer> work) {
		return new TimerHandler() {

			@Override
			public String action() {
				return action;
			}

			@Override
			public void handle(Timer timer) {
				work.accept(timer);
			}

		};
	}

	private void count(Timer timer) {
		firings.computeIfAbsent(timer.id(), id -> new AtomicInteger()).incrementAndGet();
	}

	/** A timer's status, in any market. */
	private TimerStatus status(UUID id) {
		return TimerStatus.valueOf(jdbc.sql("SELECT status FROM shared_timer WHERE id = :id")
			.param("id", id)
			.query(String.class)
			.single());
	}

	private int countInStatus(List<UUID> ids, TimerStatus status) {
		return jdbc.sql("SELECT count(*) FROM shared_timer WHERE id IN (:ids) AND status = :status")
			.param("ids", ids)
			.param("status", status.name())
			.query(Integer.class)
			.single();
	}

	private int lockedTimers(List<UUID> ids) {
		return jdbc.sql("SELECT count(*) FROM shared_timer WHERE id IN (:ids) AND status = 'SCHEDULED' AND locked_by IS NOT NULL")
			.param("ids", ids)
			.query(Integer.class)
			.single();
	}

	private void lease(UUID id, String workerId, Instant until) {
		jdbc.sql("UPDATE shared_timer SET locked_by = :worker, locked_until = :until WHERE id = :id")
			.param("worker", workerId)
			.param("until", SqlTimestamps.timestamp(until))
			.param("id", id)
			.update();
	}

	private static List<UUID> ids(List<DurableWorkQueue.Claim> claims) {
		return claims.stream().map(DurableWorkQueue.Claim::id).toList();
	}

	private Instant leaseUntil(UUID id) {
		return jdbc.sql("SELECT locked_until FROM shared_timer WHERE id = :id")
			.param("id", id)
			.query((rs, rowNum) -> SqlTimestamps.instant(rs, "locked_until"))
			.single();
	}

	private static void waitFor(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("latch not released");
			}
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}

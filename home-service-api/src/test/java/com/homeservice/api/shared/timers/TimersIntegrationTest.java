package com.homeservice.api.shared.timers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;
import com.homeservice.api.shared.work.RetryPolicy;
import com.homeservice.api.shared.work.SqlTimestamps;

/**
 * Durable, cluster-safe timers (Design §15.8). Each test runs its own scheduler instances (as
 * separate API instances would) against the shared test database, with handlers for actions only
 * that test uses, so the application's own scheduler never takes its timers.
 */
@IntegrationTest
class TimersIntegrationTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	private static final RetryPolicy FAST_RETRIES = new RetryPolicy(3, Duration.ZERO, Duration.ZERO, 1.0);

	@Autowired
	Timers timers;

	@Autowired
	DurableWorkQueue<Timer> timerQueue;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	private final List<TimerScheduler> schedulers = new ArrayList<>();

	private final String action = "test.timers." + UUID.randomUUID();

	private final Map<UUID, AtomicInteger> firings = new ConcurrentHashMap<>();

	@AfterEach
	void stopSchedulers() {
		schedulers.forEach(TimerScheduler::stop);
	}

	@Test
	void dueTimerFiresOnceAndIsMarkedFired() {
		UUID id = timers.schedule(request(clock.instant()).withPayload(Map.of("reminder", "1")));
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
	void timerDoesNotFireBeforeItIsDue() {
		UUID id = timers.schedule(request(clock.instant().plus(Duration.ofHours(1))));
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

		List<UUID> claimed = timerQueue.claim(workerId, Set.of(action), 5, Duration.ofMinutes(1));

		assertThat(claimed).hasSize(5).isSubsetOf(ids);
		assertThat(jdbc.sql("SELECT count(*) FROM shared_timer WHERE locked_by = :worker")
			.param("worker", workerId)
			.query(Integer.class)
			.single()).isEqualTo(5);
		assertThat(timerQueue.release(workerId)).isEqualTo(5);
	}

	@Test
	void timerClaimedByACrashedInstanceFiresAfterItsLeaseRunsOut() {
		UUID abandoned = timers.schedule(request(clock.instant()));
		UUID stillLeased = timers.schedule(request(clock.instant()));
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
		UUID id = timers.schedule(request(clock.instant()));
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
		UUID id = timers.schedule(request(clock.instant()));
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
		UUID single = timers.schedule(request(clock.instant()));
		UUID byTarget = timers.schedule(TimerRequest.of(target, action, clock.instant()));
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
		UUID id = timers.schedule(request(clock.instant()));
		scheduler("instance-a", defaultRetries(), this::count).fireDueTimers();

		assertThat(timers.cancel(id)).isFalse();
		assertThat(status(id)).isEqualTo(TimerStatus.FIRED);
	}

	@Test
	void schedulingWithTheSameIdempotencyKeyCreatesOneTimer() {
		TimerTarget target = TimerTarget.of("test.invoice", UUID.randomUUID());
		String key = action + ":" + target.id() + ":reminder-1";

		UUID first = timers.schedule(TimerRequest.of(target, action, clock.instant()).withIdempotencyKey(key));
		UUID second = timers.schedule(TimerRequest.of(target, action, clock.instant()).withIdempotencyKey(key));

		assertThat(second).isEqualTo(first);
		assertThat(timers.findByTarget(target)).hasSize(1);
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
		UUID later = timers.schedule(TimerRequest.of(target, action, now.plus(Duration.ofHours(2))));
		UUID sooner = timers.schedule(TimerRequest.of(target, action, now.minus(Duration.ofMinutes(5))));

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

	private TimerRequest request(Instant dueAt) {
		return TimerRequest.of(TimerTarget.of("test.record", UUID.randomUUID()), action, dueAt);
	}

	private List<UUID> scheduleDueTimers(int count) {
		List<UUID> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			ids.add(timers.schedule(request(clock.instant())));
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
		return new QueueWorker.Settings(QueueWorker.newWorkerId(name), Duration.ofMillis(20), batchSize,
				Duration.ofMinutes(1), retryPolicy, Duration.ofSeconds(10));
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

	private TimerStatus status(UUID id) {
		return timers.find(id).orElseThrow().status();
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

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}

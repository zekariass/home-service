package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.AssignmentIdempotency.Replay;
import com.homeservice.api.assignment.AssignmentIdempotency.Request;
import com.homeservice.api.assignment.AssignmentIdempotency.Run;
import com.homeservice.api.assignment.AssignmentIdempotency.Start;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Idempotency-Keys of staff creates (assignment.yaml OFFLINE AND RETRIES; fulfilment.yaml
 * IdempotencyKey): scoped to the market, the caller and the operation; a success kept in the
 * create's own transaction; a first request that never finished taken over after the lease; a final
 * refusal kept and answered again, a concurrent change not; expired keys purged by a timer.
 */
@IntegrationTest
class AssignmentIdempotencyIntegrationTest {

	static final Instant NOW = AssignmentServiceIntegrationTest.NOW;

	static final String PATH = AssignmentServiceIntegrationTest.PATH;

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentIdempotency idempotency;

	@Autowired
	AssignmentService assignments;

	@Autowired
	AssignmentProperties properties;

	@Autowired
	IdempotencyPurgeTimerHandler purgeHandler;

	@Autowired
	Timers timers;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	final UUID staff = UuidV7.next();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
	}

	@AfterEach
	void tearDown() {
		this.jdbc.sql("DELETE FROM assignment_idempotency_keys WHERE caller_id = :staff")
			.param("staff", this.staff)
			.update();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- Scope (B5) ----

	@Test
	void aKeyIsTheCallersInItsMarketOnly() {
		String key = key();
		Run first = run(ETHIOPIA, request(this.staff, key));

		assertThatExceptionOfType(IdempotencyRequestInProgressException.class).as("the same caller and market")
			.isThrownBy(() -> start(ETHIOPIA, request(this.staff, key)));
		Run otherCaller = run(ETHIOPIA, request(UuidV7.next(), key));
		Run otherMarket = run(UGANDA, request(this.staff, key));

		assertThat(otherCaller.keyId()).isNotEqualTo(first.keyId());
		assertThat(otherMarket.keyId()).isNotEqualTo(first.keyId());
		assertThat(this.jdbc.sql("SELECT market_id FROM assignment_idempotency_keys WHERE id = :id")
			.param("id", otherMarket.keyId())
			.query(UUID.class)
			.single()).isEqualTo(UGANDA);
		this.jdbc.sql("DELETE FROM assignment_idempotency_keys WHERE id = :id").param("id", otherCaller.keyId()).update();
	}

	@Test
	void anotherPathOrFieldIsAnotherFingerprint() {
		String key = key();
		run(ETHIOPIA, request(this.staff, key));

		assertThatExceptionOfType(IdempotencyKeyReusedException.class).isThrownBy(() -> start(ETHIOPIA,
				new Request(this.staff, "test-operation", key, "POST", PATH + "/other", List.of("a", "b"))));
		assertThatExceptionOfType(IdempotencyKeyReusedException.class).as("fields are length-prefixed")
			.isThrownBy(() -> start(ETHIOPIA,
					new Request(this.staff, "test-operation", key, "POST", PATH, List.of("ab", ""))));
		java.util.ArrayList<String> absent = new java.util.ArrayList<>();
		absent.add("a");
		absent.add(null);
		assertThatExceptionOfType(IdempotencyKeyReusedException.class).as("an absent field is not an empty one")
			.isThrownBy(() -> start(ETHIOPIA, new Request(this.staff, "test-operation", key, "POST", PATH, absent)));
	}

	// ---- A success, kept in the request's transaction (S3) ----

	@Test
	void aSuccessIsKeptInTheRequestsTransactionAndRollsBackWithIt() {
		String key = key();
		Run run = run(ETHIOPIA, request(this.staff, key));
		UUID assignmentId = UuidV7.next();

		assertThatExceptionOfType(IllegalStateException.class).as("outside a transaction")
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.idempotency.complete(run, 201, assignmentId)));
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> {
			this.idempotency.complete(run, 201, assignmentId);
			status.setRollbackOnly();
		}));
		assertThat(state(run.keyId())).as("rolled back with the request").isEqualTo("IN_PROGRESS");

		MarketScope.run(ETHIOPIA,
				() -> this.transactions.executeWithoutResult(status -> this.idempotency.complete(run, 201, assignmentId)));
		Start again = start(ETHIOPIA, request(this.staff, key));
		assertThat(again).isEqualTo(new Replay(201, assignmentId, null));
	}

	@Test
	void aCreateKeepsItsSuccessWithTheAssignment() {
		this.data.ensurePayBook(NOW);
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = this.data.occurrence(AssignmentServiceIntegrationTest.VISIT_DAY, LocalTime.of(10, 0),
				Duration.ofHours(2));
		String key = key();
		NewAssignment input = new NewAssignment(occurrence, 0, occurrence, provider, AssignmentMode.IDENTIFY_CANDIDATE,
				null, null, false, null);

		AssignmentView created = MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH));

		assertThat(this.jdbc.sql("""
				SELECT state || ' ' || response_status || ' ' || assignment_id FROM assignment_idempotency_keys
				WHERE caller_id = :staff AND idempotency_key = :key""")
			.param("staff", this.staff)
			.param("key", key)
			.query(String.class)
			.single()).isEqualTo("DONE 201 " + created.id());
		assertThat(MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH)).id())
			.isEqualTo(created.id());
	}

	// ---- A first request that never finished (S3) ----

	@Test
	void aKeyLeftInProgressIsTakenOverAfterTheLeaseAndTheFirstAttemptCannotCompleteIt() {
		String key = key();
		Run first = run(ETHIOPIA, request(this.staff, key));
		Duration lease = this.properties.idempotencyInProgressLease();
		assertThat(lease).isLessThan(this.properties.idempotencyKeyRetention());

		this.clock.fixAt(NOW.plus(lease).minusSeconds(1));
		assertThatExceptionOfType(IdempotencyRequestInProgressException.class).as("within the lease")
			.isThrownBy(() -> start(ETHIOPIA, request(this.staff, key)));

		this.clock.fixAt(NOW.plus(lease));
		Run second = run(ETHIOPIA, request(this.staff, key));
		assertThat(second.keyId()).isEqualTo(first.keyId());
		assertThat(second.attempt()).isNotEqualTo(first.attempt());

		assertThatExceptionOfType(OptimisticLockingFailureException.class).as("the first attempt lost the key")
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.transactions
				.executeWithoutResult(status -> this.idempotency.complete(first, 201, UuidV7.next()))));
		MarketScope.run(ETHIOPIA, () -> this.idempotency.settle(first, new AssignmentStateConflictException()));
		assertThat(state(first.keyId())).as("nor refuse it").isEqualTo("IN_PROGRESS");
		MarketScope.run(ETHIOPIA, () -> this.idempotency.settle(first, new IllegalStateException("example")));
		assertThat(state(first.keyId())).as("nor forget it").isEqualTo("IN_PROGRESS");
	}

	// ---- Refusals (S4) ----

	@Test
	void aFinalRefusalIsKeptAndAnsweredAgainWithItsErrors() {
		String key = key();
		Run run = run(ETHIOPIA, request(this.staff, key));
		MarketScope.run(ETHIOPIA, () -> this.idempotency.settle(run, new InvalidAssignmentInputException(
				"The provider cannot be assigned to this slot.",
				List.of(new InvalidAssignmentInputException.InputError("/providerId", "provider_not_assignable"),
						new InvalidAssignmentInputException.InputError("/providerId", "time_conflict")))));

		Start again = start(ETHIOPIA, request(this.staff, key));

		assertThat(again).isInstanceOfSatisfying(Replay.class, replay -> {
			assertThat(replay.status()).isEqualTo(422);
			assertThat(replay.assignmentId()).isNull();
			IdempotentRefusalReplayException refusal = replay.refusal();
			assertThat(refusal).isNotNull();
			assertThat(refusal.getStatusCode().value()).isEqualTo(422);
			assertThat(refusal.getBody().getType().toString()).isEqualTo("about:blank");
			assertThat(refusal.getBody().getTitle()).isEqualTo("Unprocessable Content");
			assertThat(refusal.getBody().getProperties()).containsEntry("errors",
					List.of(java.util.Map.of("pointer", "/providerId", "code", "provider_not_assignable"),
							java.util.Map.of("pointer", "/providerId", "code", "time_conflict")));
		});
	}

	@Test
	void aConflictIsKeptButAConcurrentChangeAndAServerErrorAreNot() {
		assertThat(AssignmentIdempotency.keptRefusal(new AssignmentStateConflictException())).hasValueSatisfying(
				kept -> {
					assertThat(kept.status()).isEqualTo(409);
					assertThat(kept.type()).isEqualTo(AssignmentStateConflictException.TYPE);
				});
		assertThat(AssignmentIdempotency.keptRefusal(new StaffingNotFoundException(UuidV7.next())))
			.hasValueSatisfying(kept -> assertThat(kept.status()).isEqualTo(404));
		assertThat(AssignmentIdempotency.keptRefusal(new OptimisticLockingFailureException("example"))).isEmpty();
		assertThat(AssignmentIdempotency.keptRefusal(new CandidateSearchBusyException(Duration.ofSeconds(1)))).isEmpty();
		assertThat(AssignmentIdempotency.keptRefusal(new IllegalStateException("example"))).isEmpty();
		assertThat(AssignmentIdempotency.keptRefusal(new IdempotencyRequestInProgressException())).as("a transient 409")
			.isEmpty();
		assertThat(AssignmentIdempotency.keptRefusal(new CandidateSearchRateLimitedException(Duration.ofSeconds(1))))
			.as("a 429")
			.isEmpty();
		assertThat(AssignmentIdempotency.keptRefusal(new IdempotentRefusalReplayException(409,
				AssignmentStateConflictException.TYPE, "Conflict", List.of()))).isEmpty();

		String key = key();
		Run run = run(ETHIOPIA, request(this.staff, key));
		MarketScope.run(ETHIOPIA,
				() -> this.idempotency.settle(run, new OptimisticLockingFailureException("example")));
		assertThat(this.jdbc.sql("SELECT count(*) FROM assignment_idempotency_keys WHERE id = :id")
			.param("id", run.keyId())
			.query(Long.class)
			.single()).as("forgotten, so its retry is decided afresh").isZero();
	}

	@Test
	void aCreateRefusedForATakenSlotIsRefusedAgainAfterTheSlotIsFree() {
		this.data.ensurePayBook(NOW);
		UUID first = this.data.cleaner("Abebe", 0, NOW);
		UUID second = this.data.cleaner("Other", 200, NOW);
		UUID occurrence = this.data.occurrence(AssignmentServiceIntegrationTest.VISIT_DAY, LocalTime.of(10, 0),
				Duration.ofHours(2));
		AssignmentView taken = MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(occurrence,
				0, occurrence, first, AssignmentMode.IDENTIFY_CANDIDATE, null, null, false, null), this.staff, key(),
				PATH));
		String key = key();
		NewAssignment input = new NewAssignment(occurrence, 1, occurrence, second, AssignmentMode.IDENTIFY_CANDIDATE,
				new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null), null, false, null);
		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH)));
		MarketScope.call(ETHIOPIA, () -> this.assignments.cancel(taken.id(),
				new AssignmentEnding(taken.lockVersion(), StaffEndReasonCode.ENTERED_IN_ERROR, null), this.staff));

		assertThatExceptionOfType(IdempotentRefusalReplayException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH)))
			.satisfies(replayed -> {
				assertThat(replayed.getStatusCode().value()).isEqualTo(409);
				assertThat(replayed.getBody().getType().toString()).isEqualTo(AssignmentStateConflictException.TYPE);
			});
	}

	// ---- Purge (N3) ----

	@Test
	void expiredKeysArePurgedByTheHourlyTimerOfTheirMarket() {
		Run ethiopian = run(ETHIOPIA, request(this.staff, key()));
		Run ugandan = run(UGANDA, request(this.staff, key()));
		Instant expires = NOW.plus(this.properties.idempotencyKeyRetention());
		Instant due = expires.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plus(Duration.ofHours(1));
		List<Timer> purges = MarketScope.call(ETHIOPIA,
				() -> this.timers.findByTarget(TimerTarget.of(AssignmentIdempotency.PURGE_TARGET_TYPE, ETHIOPIA)));
		assertThat(purges).anySatisfy(timer -> {
			assertThat(timer.action()).isEqualTo(AssignmentIdempotency.PURGE_ACTION);
			assertThat(timer.dueAt()).isEqualTo(due);
		});
		Run later = run(ETHIOPIA, request(this.staff, key()));
		assertThat(MarketScope.call(ETHIOPIA,
				() -> this.timers.findByTarget(TimerTarget.of(AssignmentIdempotency.PURGE_TARGET_TYPE, ETHIOPIA))))
			.as("one timer for the hour")
			.hasSameSizeAs(purges);

		this.clock.fixAt(expires.minusSeconds(1));
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.purgeHandler
			.handle(purges.getFirst())));
		assertThat(exists(ethiopian.keyId())).as("not expired yet").isTrue();

		this.clock.fixAt(due);
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.purgeHandler
			.handle(purges.getFirst())));
		assertThat(exists(ethiopian.keyId())).isFalse();
		assertThat(exists(later.keyId())).isFalse();
		assertThat(exists(ugandan.keyId())).as("another market's key").isTrue();
	}

	// ---- Helpers ----

	private static String key() {
		return "test-key-" + UuidV7.next();
	}

	private static Request request(UUID callerId, String key) {
		return new Request(callerId, "test-operation", key, "POST", PATH, List.of("a", "b"));
	}

	private Start start(UUID marketId, Request request) {
		return MarketScope.call(marketId, () -> this.idempotency.start(request));
	}

	private Run run(UUID marketId, Request request) {
		Start start = start(marketId, request);
		assertThat(start).isInstanceOf(Run.class);
		return (Run) start;
	}

	private String state(UUID keyId) {
		return this.jdbc.sql("SELECT state FROM assignment_idempotency_keys WHERE id = :id")
			.param("id", keyId)
			.query(String.class)
			.single();
	}

	private boolean exists(UUID keyId) {
		return this.jdbc.sql("SELECT count(*) FROM assignment_idempotency_keys WHERE id = :id")
			.param("id", keyId)
			.query(Long.class)
			.single() > 0;
	}

}

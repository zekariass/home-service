package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Staff's assignment steps under concurrency (assignment.yaml CONCURRENCY; P1.C1b review S1, S2,
 * S7): the assessments wait for the search admission limit instead of exhausting the connection
 * pool; the occurrence's row is locked before the AuditLog, so a scheduling change that locks the
 * occurrence and then appends to the AuditLog cannot deadlock with a step; a step decides on the
 * occurrence's status as it is under that lock; and two steps on one slot, one provider's time or
 * one assignment never both win.
 */
@IntegrationTest
class AssignmentConcurrencyIntegrationTest {

	static final Instant NOW = AssignmentServiceIntegrationTest.NOW;

	static final LocalDate VISIT_DAY = AssignmentServiceIntegrationTest.VISIT_DAY;

	static final String PATH = AssignmentServiceIntegrationTest.PATH;

	/** How long a competing transaction holds its lock: long enough for the step to reach it. */
	static final long HOLD_MILLIS = 1_500;

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	StaffingService staffing;

	@Autowired
	ProviderHolds holds;

	@Autowired
	AuditLog audit;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	UUID staff;

	ExecutorService threads;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = UuidV7.next();
		this.threads = Executors.newFixedThreadPool(32);
	}

	@AfterEach
	void tearDown() throws InterruptedException {
		this.threads.shutdownNow();
		this.threads.awaitTermination(30, TimeUnit.SECONDS);
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- S1: the connection pool ----

	/**
	 * More creates at once than the pool has connections: each waits for its assessment's turn of
	 * the search admission limit, holding no connection, and is refused with 503 if none comes;
	 * none fails for a connection it could not get.
	 */
	@Test
	void createsAboveTheAdmissionLimitWaitOrAreRefusedAndNeverExhaustThePool() throws Exception {
		int creates = 24;
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		List<UUID> occurrences = new ArrayList<>();
		for (int day = 0; day < creates; day++) {
			occurrences.add(this.data.occurrence(VISIT_DAY.plusDays(day), LocalTime.of(10, 0), Duration.ofHours(1)));
		}
		CountDownLatch start = new CountDownLatch(1);
		List<Future<AssignmentView>> results = new ArrayList<>();
		for (UUID occurrence : occurrences) {
			results.add(this.threads.submit(() -> {
				start.await();
				return create(occurrence, 0, occurrence, provider, AssignmentMode.IDENTIFY_CANDIDATE);
			}));
		}
		start.countDown();

		int created = 0;
		int busy = 0;
		for (Future<AssignmentView> result : results) {
			Throwable failure = failure(result);
			if (failure == null) {
				created++;
			}
			else if (failure instanceof CandidateSearchBusyException) {
				busy++;
			}
			else {
				throw new AssertionError("A create failed otherwise", failure);
			}
		}
		assertThat(created + busy).isEqualTo(creates);
		assertThat(created).isPositive();
	}

	// ---- S2: the occurrence's lock ----

	/**
	 * The review's deadlock probe: another transaction locks the occurrence's row and then appends to
	 * the market's AuditLog while an acceptance is recorded. The acceptance waits for the row before
	 * its own AuditLog entry, so both commit.
	 */
	@Test
	void aChangeThatLocksTheOccurrenceAndThenAuditsDoesNotDeadlockWithAnAcceptance() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();
		AssignmentView offered = create(occurrence, 0, occurrence, provider, AssignmentMode.OFFER);
		CountDownLatch locked = new CountDownLatch(1);

		Future<?> other = this.threads.submit(() -> MarketScope.run(ETHIOPIA,
				() -> this.transactions.executeWithoutResult(status -> {
					this.jdbc.sql("SELECT id FROM occurrences WHERE id = :id FOR UPDATE").param("id", occurrence)
						.query(UUID.class).single();
					locked.countDown();
					pause();
					this.audit.append(new AuditRecord(Actor.system("test"), "test.occurrence-change", "test.probe",
							UuidV7.next().toString(), ETHIOPIA, Map.of()));
				})));
		locked.await();
		Future<AssignmentView> accepted = this.threads.submit(() -> accept(offered));

		assertThat(failure(other)).isNull();
		assertThat(failure(accepted)).isNull();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(this.data.assignedLock(occurrence)).isTrue();
	}

	/**
	 * The occurrence is cancelled while a HELPER's acceptance is recorded: the acceptance read the
	 * occurrence as SCHEDULED before its transaction, waits for the cancellation at the occurrence's
	 * lock, and is refused on the status it then reads.
	 */
	@Test
	void aHelpersAcceptanceRacingTheOccurrencesCancellationIsRefused() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();
		StaffingView team = MarketScope.call(ETHIOPIA, () -> this.staffing.replaceSlots(occurrence,
				new StaffingSlotsChange(0, List.of(new StaffingSlotsChange.Slot(occurrence, AssignmentRole.LEAD, null),
						new StaffingSlotsChange.Slot(null, AssignmentRole.HELPER, null))),
				this.staff));
		UUID helperSlot = team.slots().get(1).slotId();
		AssignmentView offered = create(occurrence, 1, helperSlot, provider, AssignmentMode.OFFER);

		Future<?> cancellation = changeOccurrence(occurrence, "status = 'CANCELLED'");
		Throwable refused = failure(this.threads.submit(() -> accept(offered)));

		assertThat(failure(cancellation)).isNull();
		assertThat(refused).isInstanceOf(AssignmentStateConflictException.class);
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(activeCommitments(offered.id())).isZero();
		assertThat(this.data.assignedLock(occurrence)).isFalse();
	}

	/** The visit begins while its LEAD is released: the release waits for it and is refused. */
	@Test
	void aLeadsReleaseRacingTheVisitsStartIsRefused() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();
		AssignmentView accepted = MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(occurrence,
				0, occurrence, provider, AssignmentMode.RECORD_ACCEPTANCE, null, null, false,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW)), this.staff, key(), PATH));

		Future<?> start = changeOccurrence(occurrence, "status = 'ARRIVED'");
		Throwable refused = failure(this.threads.submit(() -> MarketScope.call(ETHIOPIA,
				() -> this.assignments.release(accepted.id(),
						new AssignmentEnding(accepted.lockVersion(), StaffEndReasonCode.STAFFING_CHANGED, null),
						this.staff))));

		assertThat(failure(start)).isNull();
		assertThat(refused).isInstanceOf(AssignmentStateConflictException.class);
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(activeCommitments(accepted.id())).isOne();
		assertThat(this.data.assignedLock(occurrence)).isTrue();
	}

	/** The visit begins while staff record its LEAD's acceptance: the create waits for it and is refused. */
	@Test
	void aLeadsCreateRacingTheVisitsStartIsRefused() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();

		Future<?> start = changeOccurrence(occurrence, "status = 'ARRIVED'");
		Throwable refused = failure(this.threads.submit(() -> MarketScope.call(ETHIOPIA,
				() -> this.assignments.create(new NewAssignment(occurrence, 0, occurrence, provider,
						AssignmentMode.RECORD_ACCEPTANCE, null, null, false,
						new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW)), this.staff, key(), PATH))));

		assertThat(failure(start)).isNull();
		assertThat(refused).isInstanceOf(AssignmentStateConflictException.class);
		assertThat(activeHolds(provider)).isZero();
		assertThat(this.data.assignedLock(occurrence)).isFalse();
	}

	/** The visit is moved while a provider is assigned to it: the create's hold was for the old times. */
	@Test
	void aCreateRacingAMoveOfTheVisitIsRefusedAsAConcurrentChange() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();

		Future<?> move = changeOccurrence(occurrence,
				"starts_at = starts_at + interval '1 hour', ends_at = ends_at + interval '1 hour'");
		Throwable refused = failure(this.threads.submit(
				() -> create(occurrence, 0, occurrence, provider, AssignmentMode.IDENTIFY_CANDIDATE)));

		assertThat(failure(move)).isNull();
		assertThat(refused).isInstanceOf(OptimisticLockingFailureException.class);
		assertThat(activeHolds(provider)).isZero();
	}

	// ---- S7: races ----

	/** The expiry timer and a recorded acceptance at {@code respondBy}: the offer expires once. */
	@Test
	void anAcceptanceAndTheExpiryTimerOfOneOfferEndItOnce() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();
		AssignmentView offered = create(occurrence, 0, occurrence, provider, AssignmentMode.OFFER);
		this.clock.fixAt(offered.respondBy());
		CountDownLatch start = new CountDownLatch(1);

		Future<?> timer = this.threads.submit(() -> {
			start.await();
			MarketScope.run(ETHIOPIA, () -> this.assignments.responseDue(offered.id()));
			return null;
		});
		Future<AssignmentView> accept = this.threads.submit(() -> {
			start.await();
			return accept(offered);
		});
		start.countDown();

		assertThat(failure(timer)).isNull();
		assertThat(failure(accept)).isInstanceOfAny(AssignmentStateConflictException.class,
				OptimisticLockingFailureException.class);
		AssignmentView ended = get(offered.id());
		assertThat(ended.status()).isEqualTo(AssignmentStatus.EXPIRED);
		assertThat(ended.history()).extracting(AssignmentView.HistoryEntry::to)
			.containsExactly(AssignmentStatus.CANDIDATE_IDENTIFIED, AssignmentStatus.AWAITING_RESPONSE,
					AssignmentStatus.EXPIRED);
		assertThat(commitments(offered.id())).isZero();
	}

	/** A withdrawal and an acceptance of one offer: exactly one wins, and the provider's time agrees. */
	@Test
	void aWithdrawalAndAnAcceptanceOfOneOfferCannotBothWin() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID occurrence = occurrence();
		AssignmentView offered = create(occurrence, 0, occurrence, provider, AssignmentMode.OFFER);
		CountDownLatch start = new CountDownLatch(1);

		Future<AssignmentView> cancel = this.threads.submit(() -> {
			start.await();
			return MarketScope.call(ETHIOPIA, () -> this.assignments.cancel(offered.id(),
					new AssignmentEnding(offered.lockVersion(), StaffEndReasonCode.CHOSE_ANOTHER_PROVIDER, null),
					this.staff));
		});
		Future<AssignmentView> accept = this.threads.submit(() -> {
			start.await();
			return accept(offered);
		});
		start.countDown();

		Throwable cancelFailure = failure(cancel);
		Throwable acceptFailure = failure(accept);
		assertThat((cancelFailure == null) ^ (acceptFailure == null)).as("exactly one wins").isTrue();
		AssignmentView after = get(offered.id());
		if (cancelFailure == null) {
			assertThat(after.status()).isEqualTo(AssignmentStatus.CANCELLED);
			assertThat(commitments(offered.id())).isZero();
			assertThat(after.hold().status()).isEqualTo(ProviderHoldStatus.RELEASED);
		}
		else {
			assertThat(after.status()).isEqualTo(AssignmentStatus.ACCEPTED);
			assertThat(activeCommitments(offered.id())).isOne();
		}
		assertThat((cancelFailure != null) ? cancelFailure : acceptFailure)
			.isInstanceOfAny(AssignmentStateConflictException.class, OptimisticLockingFailureException.class);
	}

	/** Two creates of one provider for overlapping visits: one holds the time, the other is refused. */
	@Test
	void twoCreatesOfOneProviderOnOverlappingVisitsCannotBothHoldTheTime() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID morning = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
		UUID overlapping = this.data.occurrence(VISIT_DAY, LocalTime.of(11, 0), Duration.ofHours(2));

		List<Throwable> failures = together(
				() -> create(morning, 0, morning, provider, AssignmentMode.IDENTIFY_CANDIDATE),
				() -> create(overlapping, 0, overlapping, provider, AssignmentMode.IDENTIFY_CANDIDATE));

		assertThat(failures).filteredOn(failure -> failure == null).hasSize(1);
		Throwable refused = failures.stream().filter(failure -> failure != null).findFirst().orElseThrow();
		if (refused instanceof InvalidAssignmentInputException invalid) {
			assertThat(invalid.errors()).contains(
					new InvalidAssignmentInputException.InputError("/providerId", "time_conflict"));
		}
		else {
			assertThat(refused).isInstanceOf(ProviderHoldConflictException.class);
		}
		assertThat(activeHolds(provider)).isOne();
	}

	/** Two creates for one slot: one takes it, the other is refused. */
	@Test
	void twoCreatesOnOneSlotCannotBothTakeIt() throws Exception {
		UUID first = this.data.cleaner("Abebe", 0, NOW);
		UUID second = this.data.cleaner("Other", 200, NOW);
		UUID occurrence = occurrence();

		List<Throwable> failures = together(
				() -> create(occurrence, 0, occurrence, first, AssignmentMode.IDENTIFY_CANDIDATE),
				() -> create(occurrence, 0, occurrence, second, AssignmentMode.IDENTIFY_CANDIDATE));

		assertThat(failures).filteredOn(failure -> failure == null).hasSize(1);
		assertThat(failures).filteredOn(failure -> failure != null)
			.singleElement()
			.isInstanceOfAny(AssignmentStateConflictException.class, OptimisticLockingFailureException.class);
		assertThat(MarketScope.call(ETHIOPIA, () -> this.staffing.get(occurrence)).slots().getFirst().status())
			.isEqualTo(StaffingSlotStatus.PENDING);
	}

	/**
	 * A create waits for the provider's work lock, held by another transaction that holds the
	 * provider's time, and then counts that time (B10): the two visits do not overlap, but together
	 * they pass the illustrative 600 minutes a day.
	 */
	@Test
	void aCreateWaitsForTheProvidersWorkLockAndCountsTheTimeHeldMeanwhile() throws Exception {
		UUID provider = this.data.cleaner("Abebe", 0, NOW);
		UUID afternoon = this.data.occurrence(VISIT_DAY, LocalTime.of(13, 0), Duration.ofHours(6));
		Instant morningStart = VISIT_DAY.atTime(6, 0).atZone(StaffingTestData.ADDIS_ABABA).toInstant();
		UUID offer = this.data.providers.offer();
		CountDownLatch held = new CountDownLatch(1);

		Future<?> other = this.threads.submit(() -> MarketScope.run(ETHIOPIA,
				() -> this.transactions.executeWithoutResult(status -> {
					this.holds.placeForOffer(offer, 1, provider, morningStart, morningStart.plus(Duration.ofHours(6)),
							NOW.plus(Duration.ofHours(1)));
					held.countDown();
					pause();
				})));
		held.await();
		long started = System.nanoTime();
		Throwable refused = failure(this.threads.submit(
				() -> create(afternoon, 0, afternoon, provider, AssignmentMode.IDENTIFY_CANDIDATE)));
		long waitedMillis = (System.nanoTime() - started) / 1_000_000;

		assertThat(failure(other)).isNull();
		assertThat(refused).isInstanceOfSatisfying(InvalidAssignmentInputException.class, invalid -> assertThat(
				invalid.errors()).contains(new InvalidAssignmentInputException.InputError("/providerId", "work_limit")));
		assertThat(waitedMillis).as("waited for the work lock").isGreaterThanOrEqualTo(HOLD_MILLIS / 2);
	}

	// ---- Helpers ----

	private UUID occurrence() {
		return this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
	}

	private AssignmentView create(UUID occurrenceId, long lockVersion, UUID slotId, UUID providerId,
			AssignmentMode mode) {
		// With an override in case the provider needs one (a visit outside their usual availability).
		return MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(occurrenceId, lockVersion,
				slotId, providerId, mode, new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null),
				null, false, null), this.staff, key(), PATH));
	}

	private AssignmentView accept(AssignmentView offered) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.recordResponse(offered.id(), new AssignmentAnswer(
				offered.lockVersion(), RecordedResponse.ACCEPTED, ResponseChannel.PHONE, this.clock.instant(), null, null),
				this.staff));
	}

	private AssignmentView get(UUID assignmentId) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.get(assignmentId));
	}

	/**
	 * Another transaction that changes the occurrence (as scheduling or fulfilment would), holding its
	 * row lock for {@link #HOLD_MILLIS}; returns once it holds the lock.
	 * @param assignments the SQL SET list, a constant of the test
	 */
	private Future<?> changeOccurrence(UUID occurrenceId, String assignments) throws InterruptedException {
		CountDownLatch locked = new CountDownLatch(1);
		Future<?> change = this.threads.submit(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("UPDATE occurrences SET " + assignments + " WHERE id = :id").param("id", occurrenceId).update();
			locked.countDown();
			pause();
		}));
		locked.await();
		return change;
	}

	@SafeVarargs
	private List<Throwable> together(Callable<AssignmentView>... calls) throws InterruptedException {
		CountDownLatch start = new CountDownLatch(1);
		List<Future<AssignmentView>> futures = new ArrayList<>();
		for (Callable<AssignmentView> call : calls) {
			futures.add(this.threads.submit(() -> {
				start.await();
				return call.call();
			}));
		}
		start.countDown();
		List<Throwable> failures = new ArrayList<>();
		for (Future<AssignmentView> future : futures) {
			failures.add(failure(future));
		}
		return failures;
	}

	private static @Nullable Throwable failure(Future<?> future) throws InterruptedException {
		try {
			future.get(120, TimeUnit.SECONDS);
			return null;
		}
		catch (ExecutionException ex) {
			return ex.getCause();
		}
		catch (java.util.concurrent.TimeoutException ex) {
			throw new AssertionError("Still running after 120 s", ex);
		}
	}

	private static void pause() {
		try {
			Thread.sleep(HOLD_MILLIS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static String key() {
		return "test-key-" + UuidV7.next();
	}

	private long commitments(UUID assignmentId) {
		return this.jdbc.sql("SELECT count(*) FROM provider_time_blocks WHERE owner_id = :id AND kind = 'COMMITMENT'")
			.param("id", assignmentId)
			.query(Long.class)
			.single();
	}

	private long activeCommitments(UUID assignmentId) {
		return this.jdbc
			.sql("SELECT count(*) FROM provider_time_blocks WHERE owner_id = :id AND kind = 'COMMITMENT' AND active")
			.param("id", assignmentId)
			.query(Long.class)
			.single();
	}

	private long activeHolds(UUID providerId) {
		return this.jdbc
			.sql("SELECT count(*) FROM provider_time_blocks WHERE provider_id = :id AND kind = 'HOLD' AND active")
			.param("id", providerId)
			.query(Long.class)
			.single();
	}

}

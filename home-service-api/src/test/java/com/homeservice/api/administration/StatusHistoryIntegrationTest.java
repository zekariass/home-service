package com.homeservice.api.administration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SampleDoor;
import com.homeservice.api.shared.statemachine.SampleDoor.Context;
import com.homeservice.api.shared.statemachine.SampleDoor.Event;
import com.homeservice.api.shared.statemachine.SampleDoor.State;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The status history against a real database, through a small sample "door service" that applies
 * transitions the way a module does: market scope entered first, then engine, new status and
 * history row in one transaction.
 * <p>
 * The history is append-only, so tests cannot delete their rows afterwards (AGENTS.md section 6).
 * Each test uses fresh door IDs instead, and only counts rows of its own doors.
 */
@IntegrationTest
class StatusHistoryIntegrationTest {

	private static final String RECORD_TYPE = "sample.door";

	private static final String SOURCE = "test-suite";

	private static final Actor CUSTOMER = Actor.customer("customer-1");

	@Autowired
	StatusHistory history;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	/** The seeded Ethiopia and Uganda markets (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	private final UUID marketId = ETHIOPIA;

	private final DoorService doors = new DoorService();

	/**
	 * The tests generated from the sample table, run through the door service: every allowed
	 * transition adds exactly one history row with the right content after the door's initial
	 * status, and every rejected one adds none.
	 */
	@TestFactory
	Stream<DynamicNode> everyGeneratedTransitionWritesExactlyOneHistoryRow() {
		return TransitionTableTestFactory.forTable(SampleDoor.TABLE, SampleDoor.FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID doorId = this.doors.install(from);
				TransitionResult<State, Event> result;
				try {
					result = this.doors.apply(doorId, event, actor, context);
				}
				catch (TransitionRejectedException rejected) {
					assertThat(timeline(doorId)).as("history after a rejected transition").hasSize(1);
					throw rejected;
				}
				List<StatusHistoryEntry> timeline = timeline(doorId);
				assertThat(timeline).as("history after one transition").hasSize(2);
				assertThat(timeline.getLast()).satisfies(entry -> {
					assertThat(entry.sequence()).isEqualTo(2);
					assertThat(entry.previousStatus()).isEqualTo(from.name());
					assertThat(entry.newStatus()).isEqualTo(result.to().name());
					assertThat(entry.event()).isEqualTo(event.name());
					assertThat(entry.actor()).isEqualTo(actor);
				});
				return result;
			})
			.tests();
	}

	@Test
	void everyTransitionWritesExactlyOneRowAndTheTimelineListsThemInOrder() {
		UUID doorId = UuidV7.next();
		Instant installedAt = Instant.parse("2026-12-01T08:00:00.123456789Z");
		inTransaction(() -> this.history.recordTransition(StatusChange.created(RECORD_TYPE, doorId, this.marketId,
				State.CLOSED, "INSTALL", Actor.staff("staff-1"), "admin-console", "New door", installedAt)));
		this.doors.statuses.put(doorId, State.CLOSED);

		this.doors.apply(doorId, Event.OPEN_DOOR, CUSTOMER, Context.WITH_KEY);
		this.doors.apply(doorId, Event.CLOSE_DOOR, Actor.system("auto-close"), Context.WITH_KEY);
		this.doors.apply(doorId, Event.LOCK, CUSTOMER, Context.WITH_KEY);

		List<StatusHistoryEntry> timeline = timeline(doorId);
		assertThat(timeline).extracting(StatusHistoryEntry::sequence).containsExactly(1L, 2L, 3L, 4L);
		assertThat(timeline).extracting(StatusHistoryEntry::previousStatus)
			.containsExactly(null, "CLOSED", "OPEN", "CLOSED");
		assertThat(timeline).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("CLOSED", "OPEN", "CLOSED", "LOCKED");
		assertThat(timeline).extracting(StatusHistoryEntry::event)
			.containsExactly("INSTALL", "OPEN_DOOR", "CLOSE_DOOR", "LOCK");
		assertThat(timeline).extracting(StatusHistoryEntry::actor)
			.containsExactly(Actor.staff("staff-1"), CUSTOMER, Actor.system("auto-close"), CUSTOMER);
		StatusHistoryEntry installed = timeline.getFirst();
		assertThat(installed.recordType()).isEqualTo(RECORD_TYPE);
		assertThat(installed.recordId()).isEqualTo(doorId);
		assertThat(installed.marketId()).isEqualTo(this.marketId);
		assertThat(installed.source()).isEqualTo("admin-console");
		assertThat(installed.reason()).isEqualTo("New door");
		assertThat(installed.occurredAt()).isEqualTo(installedAt.truncatedTo(ChronoUnit.MICROS));
		assertThat(installed.recordedAt()).isAfter(installedAt);
		assertThat(rowCount(doorId)).isEqualTo(4);
	}

	@Test
	void anIllegalTransitionIsRejectedAndWritesNoRow() {
		UUID doorId = this.doors.install(State.OPEN);

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> this.doors.apply(doorId, Event.LOCK, CUSTOMER, Context.WITH_KEY))
			.withMessage("sample.door: event LOCK is not allowed in state OPEN (no such row in the transition table)");
		assertThat(rowCount(doorId)).isOne();
	}

	@Test
	void aRolledBackTransactionLeavesNoRow() {
		UUID doorId = this.doors.install(State.CLOSED);

		assertThatThrownBy(() -> inTransaction(() -> {
			this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR));
			throw new IllegalStateException("the status update failed");
		})).hasMessage("the status update failed");
		assertThat(rowCount(doorId)).isOne();
	}

	@Test
	void recordingOutsideATransactionIsRefused() {
		UUID doorId = this.doors.install(State.CLOSED);

		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> MarketScope.run(this.marketId,
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR))));
		assertThat(rowCount(doorId)).isOne();
	}

	@Test
	void recordingWithoutTheRecordsMarketScopeIsRefused() {
		UUID doorId = this.doors.install(State.CLOSED);
		StatusChange change = change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR);

		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(
				() -> new TransactionTemplate(this.transactionManager).execute(status -> this.history.recordTransition(change)));
		assertThatIllegalStateException()
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> new TransactionTemplate(this.transactionManager)
				.execute(status -> this.history.recordTransition(change))))
			.withMessage("Market %s is not the current market %s: enter its MarketScope before the transaction starts",
					ETHIOPIA, UGANDA);
		assertThat(rowCount(doorId)).isOne();
	}

	@Test
	void recordingTheSameTransitionTwiceIsAConflict() {
		UUID doorId = this.doors.install(State.CLOSED);
		inTransaction(() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

		assertThatExceptionOfType(StatusHistoryConflictException.class)
			.isThrownBy(() -> inTransaction(
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR))))
			.withMessage("Status history of sample.door %s is out of step: its last recorded status is OPEN, but this "
					+ "transition starts from CLOSED", doorId)
			.satisfies(conflict -> {
				assertThat(conflict.recordType()).isEqualTo(RECORD_TYPE);
				assertThat(conflict.recordId()).isEqualTo(doorId);
			});
		assertThat(rowCount(doorId)).isEqualTo(2);
	}

	@Test
	void theFirstEntryOfARecordMustBeItsInitialStatus() {
		UUID doorId = UuidV7.next();

		// A caller bug, never a race: not a StatusHistoryConflictException, so the API answers 500.
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> inTransaction(
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR))))
			.withMessage("Status history of sample.door %s is out of step: it has no recorded history, so its first "
					+ "entry must be its initial status (no previous status), but this transition starts from CLOSED",
					doorId);
		assertThat(rowCount(doorId)).isZero();
	}

	@Test
	void aSecondInitialStatusIsAConflict() {
		UUID doorId = this.doors.install(State.CLOSED);

		assertThatExceptionOfType(StatusHistoryConflictException.class)
			.isThrownBy(() -> inTransaction(() -> this.history.recordTransition(StatusChange.created(RECORD_TYPE, doorId,
					this.marketId, State.OPEN, "INSTALL", CUSTOMER, SOURCE, null, this.clock.instant()))));
		assertThat(rowCount(doorId)).isOne();
	}

	/**
	 * Two transactions record a transition of the same door from the same status. The second
	 * reads the history before the first commits, so it passes the continuity check; the unique
	 * per-record sequence number makes its insert fail once the first commits.
	 */
	@Test
	void concurrentTransitionsFromTheSameStatusRecordOnlyOne() throws Exception {
		UUID doorId = this.doors.install(State.CLOSED);
		CountDownLatch firstRecorded = new CountDownLatch(1);
		CountDownLatch firstMayCommit = new CountDownLatch(1);

		CompletableFuture<StatusHistoryEntry> first = CompletableFuture.supplyAsync(() -> inTransaction(() -> {
			StatusHistoryEntry entry = this.history
				.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR));
			firstRecorded.countDown();
			await(firstMayCommit);
			return entry;
		}));
		await(firstRecorded);
		CompletableFuture<StatusHistoryEntry> second = CompletableFuture.supplyAsync(() -> inTransaction(
				() -> this.history.recordTransition(change(doorId, State.CLOSED, State.LOCKED, Event.LOCK))));
		// Give the second transaction time to read the history and block on the first's insert.
		Thread.sleep(500);
		firstMayCommit.countDown();

		assertThat(first.get(30, TimeUnit.SECONDS).newStatus()).isEqualTo("OPEN");
		assertThatExceptionOfType(ExecutionException.class).isThrownBy(() -> second.get(30, TimeUnit.SECONDS))
			.havingCause()
			.isInstanceOf(StatusHistoryConflictException.class)
			.withMessageEndingWith("another transaction recorded a transition of it at the same time")
			.withCauseInstanceOf(DuplicateKeyException.class);
		assertThat(timeline(doorId)).extracting(StatusHistoryEntry::newStatus).containsExactly("CLOSED", "OPEN");
	}

	@Test
	void theTimelineIsScopedToTheMarket() {
		UUID doorId = this.doors.install(State.CLOSED);

		assertThat(MarketScope.call(UGANDA, () -> this.history.timeline(UGANDA, RECORD_TYPE, doorId))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> this.history.timeline(ETHIOPIA, "sample.window", doorId))).isEmpty();
		assertThat(timeline(doorId)).hasSize(1);
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.history.timeline(ETHIOPIA, RECORD_TYPE, doorId));
		assertThatIllegalStateException()
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.history.timeline(ETHIOPIA, RECORD_TYPE, doorId)));
	}

	@Test
	void theCorrelationIdIsTakenFromTheLoggingContext() {
		UUID doorId = this.doors.install(State.CLOSED);
		MDC.put("correlationId", "test-correlation-1");
		try {
			StatusHistoryEntry entry = inTransaction(
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

			assertThat(entry.correlationId()).isEqualTo("test-correlation-1");
		}
		finally {
			MDC.remove("correlationId");
		}
		assertThat(timeline(doorId)).extracting(StatusHistoryEntry::correlationId)
			.containsExactly(null, "test-correlation-1");
	}

	@Test
	void historyRowsCannotBeChangedOrDeleted() {
		UUID doorId = this.doors.install(State.CLOSED);

		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("update status_history set new_status = 'LOCKED' where record_id = :id")
				.param("id", doorId)
				.update())
			.withMessageContaining("status_history is append-only: UPDATE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("delete from status_history where record_id = :id")
				.param("id", doorId)
				.update())
			.withMessageContaining("status_history is append-only: DELETE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("truncate status_history").update())
			.withMessageContaining("status_history is append-only: TRUNCATE is not allowed");
		assertThat(timeline(doorId)).singleElement().extracting(StatusHistoryEntry::newStatus).isEqualTo("CLOSED");
	}

	@Test
	void invalidChangesAreRefusedBeforeAnythingIsWritten() {
		UUID doorId = UuidV7.next();
		Instant now = this.clock.instant();

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange("Sample Door",
				doorId, this.marketId, "CLOSED", "OPEN", "OPEN_DOOR", CUSTOMER, SOURCE, null, now));
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange(RECORD_TYPE,
				doorId, this.marketId, "CLOSED", "OPEN", "OPEN_DOOR", CUSTOMER, "Admin Console", null, now));
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange(RECORD_TYPE,
				doorId, this.marketId, "CLOSED", " ", "OPEN_DOOR", CUSTOMER, SOURCE, null, now));
	}

	private StatusChange change(UUID doorId, State from, State to, Event event) {
		return new StatusChange(RECORD_TYPE, doorId, this.marketId, from.name(), to.name(), event.name(), CUSTOMER,
				SOURCE, null, this.clock.instant());
	}

	private List<StatusHistoryEntry> timeline(UUID doorId) {
		return MarketScope.call(this.marketId, () -> this.history.timeline(this.marketId, RECORD_TYPE, doorId));
	}

	private long rowCount(UUID doorId) {
		return this.jdbc.sql("select count(*) from status_history where record_id = :id")
			.param("id", doorId)
			.query(Long.class)
			.single();
	}

	/** Enters the Ethiopia market scope, then runs {@code work} in a transaction. */
	private <T> T inTransaction(Supplier<T> work) {
		return MarketScope.call(this.marketId,
				() -> new TransactionTemplate(this.transactionManager).execute(status -> work.get()));
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("timed out waiting for the other transaction");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * How a module applies a transition: in one transaction, apply the table, store the new status
	 * and record the history row. The current statuses live in memory here; a real module stores
	 * them, with a version column, on its own record.
	 */
	private final class DoorService {

		final Map<UUID, State> statuses = new ConcurrentHashMap<>();

		/** Creates a door in {@code status}, recording its initial status. */
		UUID install(State status) {
			UUID doorId = UuidV7.next();
			inTransaction(() -> StatusHistoryIntegrationTest.this.history.recordTransition(
					StatusChange.created(RECORD_TYPE, doorId, StatusHistoryIntegrationTest.this.marketId, status,
							"INSTALL", Actor.staff("staff-1"), SOURCE, null,
							StatusHistoryIntegrationTest.this.clock.instant())));
			this.statuses.put(doorId, status);
			return doorId;
		}

		TransitionResult<State, Event> apply(UUID doorId, Event event, Actor actor, Context context) {
			return inTransaction(() -> {
				TransitionResult<State, Event> result = SampleDoor.TABLE.apply(this.statuses.get(doorId), event, actor,
						context);
				StatusHistoryIntegrationTest.this.history.recordTransition(RECORD_TYPE, doorId,
						StatusHistoryIntegrationTest.this.marketId, result, SOURCE, null,
						StatusHistoryIntegrationTest.this.clock.instant());
				this.statuses.put(doorId, result.to());
				return result;
			});
		}

	}

}

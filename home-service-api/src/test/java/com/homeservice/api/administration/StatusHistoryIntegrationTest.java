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
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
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
 * transitions the way a module does: engine, new status and history row in one transaction.
 */
@IntegrationTest
class StatusHistoryIntegrationTest {

	private static final String RECORD_TYPE = "sample.door";

	private static final String SOURCE = "test-suite";

	@Autowired
	StatusHistory history;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	private final UUID marketId = UUID.randomUUID();

	/**
	 * The tests generated from the sample table, run through the door service: every allowed
	 * transition writes exactly one history row with the right content, and every rejected one
	 * writes none.
	 */
	@TestFactory
	Stream<DynamicNode> everyGeneratedTransitionWritesExactlyOneHistoryRow() {
		DoorService doors = new DoorService();
		return TransitionTableTestFactory.forTable(SampleDoor.TABLE, SampleDoor.FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID doorId = doors.install(from);
				TransitionResult<State, Event> result;
				try {
					result = doors.apply(doorId, event, actor, context);
				}
				catch (TransitionRejectedException rejected) {
					assertThat(timeline(doorId)).as("history rows after a rejected transition").isEmpty();
					throw rejected;
				}
				assertThat(timeline(doorId)).as("history rows after one transition").singleElement().satisfies(entry -> {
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
		DoorService doors = new DoorService();
		UUID doorId = UUID.randomUUID();
		Instant installedAt = Instant.parse("2026-12-01T08:00:00.123456789Z");
		inTransaction(() -> this.history.recordTransition(new StatusChange(RECORD_TYPE, doorId, this.marketId, null,
				State.CLOSED.name(), "INSTALL", Actor.staff("staff-1"), "admin-console", "New door", installedAt)));
		doors.statuses.put(doorId, State.CLOSED);

		doors.apply(doorId, Event.OPEN_DOOR, Actor.customer("customer-1"), Context.WITH_KEY);
		doors.apply(doorId, Event.CLOSE_DOOR, Actor.system("auto-close"), Context.WITH_KEY);
		doors.apply(doorId, Event.LOCK, Actor.customer("customer-1"), Context.WITH_KEY);

		List<StatusHistoryEntry> timeline = timeline(doorId);
		assertThat(timeline).hasSize(4);
		assertThat(timeline).extracting(StatusHistoryEntry::previousStatus).containsExactly(null, "CLOSED", "OPEN",
				"CLOSED");
		assertThat(timeline).extracting(StatusHistoryEntry::newStatus).containsExactly("CLOSED", "OPEN", "CLOSED",
				"LOCKED");
		assertThat(timeline).extracting(StatusHistoryEntry::event).containsExactly("INSTALL", "OPEN_DOOR",
				"CLOSE_DOOR", "LOCK");
		assertThat(timeline).extracting(StatusHistoryEntry::actor).containsExactly(Actor.staff("staff-1"),
				Actor.customer("customer-1"), Actor.system("auto-close"), Actor.customer("customer-1"));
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
		DoorService doors = new DoorService();
		UUID doorId = doors.install(State.OPEN);

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> doors.apply(doorId, Event.LOCK, Actor.customer("customer-1"), Context.WITH_KEY))
			.withMessage("sample.door: event LOCK is not allowed in state OPEN (no such row in the transition table)");
		assertThat(rowCount(doorId)).isZero();
	}

	@Test
	void aRolledBackTransactionLeavesNoRow() {
		UUID doorId = UUID.randomUUID();

		assertThatThrownBy(() -> inTransaction(() -> {
			this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR));
			throw new IllegalStateException("the status update failed");
		})).hasMessage("the status update failed");
		assertThat(rowCount(doorId)).isZero();
	}

	@Test
	void recordingOutsideATransactionIsRefused() {
		UUID doorId = UUID.randomUUID();

		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));
		assertThat(rowCount(doorId)).isZero();
	}

	@Test
	void recordingTheSameTransitionTwiceIsRefused() {
		UUID doorId = UUID.randomUUID();
		inTransaction(() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

		assertThatIllegalStateException()
			.isThrownBy(() -> inTransaction(
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR))))
			.withMessage("Status history of sample.door %s is out of step: its last recorded status is OPEN, but this "
					+ "transition starts from CLOSED", doorId);
		assertThat(rowCount(doorId)).isOne();
	}

	@Test
	void theTimelineIsScopedToTheMarket() {
		UUID doorId = UUID.randomUUID();
		inTransaction(() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

		assertThat(this.history.timeline(UUID.randomUUID(), RECORD_TYPE, doorId)).isEmpty();
		assertThat(this.history.timeline(this.marketId, "sample.window", doorId)).isEmpty();
		assertThat(this.history.timeline(this.marketId, RECORD_TYPE, doorId)).hasSize(1);
	}

	@Test
	void theCorrelationIdIsTakenFromTheLoggingContext() {
		UUID doorId = UUID.randomUUID();
		MDC.put("correlationId", "test-correlation-1");
		try {
			StatusHistoryEntry entry = inTransaction(
					() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

			assertThat(entry.correlationId()).isEqualTo("test-correlation-1");
		}
		finally {
			MDC.remove("correlationId");
		}
		assertThat(timeline(doorId)).singleElement()
			.extracting(StatusHistoryEntry::correlationId)
			.isEqualTo("test-correlation-1");
	}

	@Test
	void historyRowsCannotBeChangedOrDeleted() {
		UUID doorId = UUID.randomUUID();
		inTransaction(() -> this.history.recordTransition(change(doorId, State.CLOSED, State.OPEN, Event.OPEN_DOOR)));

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
		assertThat(timeline(doorId)).singleElement().extracting(StatusHistoryEntry::newStatus).isEqualTo("OPEN");
	}

	@Test
	void invalidChangesAreRefusedBeforeAnythingIsWritten() {
		UUID doorId = UUID.randomUUID();
		Instant now = Instant.now(this.clock);

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange("Sample Door",
				doorId, this.marketId, "CLOSED", "OPEN", "OPEN_DOOR", Actor.customer("c"), SOURCE, null, now));
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange(RECORD_TYPE,
				doorId, this.marketId, "CLOSED", "OPEN", "OPEN_DOOR", Actor.customer("c"), "Admin Console", null, now));
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new StatusChange(RECORD_TYPE,
				doorId, this.marketId, "CLOSED", " ", "OPEN_DOOR", Actor.customer("c"), SOURCE, null, now));
	}

	private StatusChange change(UUID doorId, State from, State to, Event event) {
		return new StatusChange(RECORD_TYPE, doorId, this.marketId, from.name(), to.name(), event.name(),
				Actor.customer("customer-1"), SOURCE, null, Instant.now(this.clock));
	}

	private List<StatusHistoryEntry> timeline(UUID doorId) {
		return this.history.timeline(this.marketId, RECORD_TYPE, doorId);
	}

	private long rowCount(UUID doorId) {
		return this.jdbc.sql("select count(*) from status_history where record_id = :id")
			.param("id", doorId)
			.query(Long.class)
			.single();
	}

	private <T> T inTransaction(java.util.function.Supplier<T> work) {
		return new TransactionTemplate(this.transactionManager).execute(status -> work.get());
	}

	/**
	 * How a module applies a transition: in one transaction, apply the table, store the new status
	 * and record the history row. The current statuses live in memory here; a real module stores
	 * them on its own record.
	 */
	private final class DoorService {

		final Map<UUID, State> statuses = new ConcurrentHashMap<>();

		UUID install(State status) {
			UUID doorId = UUID.randomUUID();
			this.statuses.put(doorId, status);
			return doorId;
		}

		TransitionResult<State, Event> apply(UUID doorId, Event event, Actor actor, Context context) {
			return inTransaction(() -> {
				TransitionResult<State, Event> result = SampleDoor.TABLE.apply(this.statuses.get(doorId), event, actor,
						context);
				StatusHistoryIntegrationTest.this.history.recordTransition(RECORD_TYPE, doorId,
						StatusHistoryIntegrationTest.this.marketId, result, SOURCE, null,
						Instant.now(StatusHistoryIntegrationTest.this.clock));
				this.statuses.put(doorId, result.to());
				return result;
			});
		}

	}

}

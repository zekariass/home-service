package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.communications.persistence.FollowUpTaskEntity;
import com.homeservice.api.communications.persistence.FollowUpTaskRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The follow-up task table, every row, disallowed actor and missing (state, event) pair, run against
 * the database through {@link FollowUpTaskService}'s transition code: the stored status and the
 * task's status history are read back, and the history starts with the task's created entry.
 */
@IntegrationTest
class FollowUpTaskLifecycleIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final String STAFF = "0195c0de-0000-7000-8000-00000000a001";

	static final Instant NOW = Instant.parse("2027-01-12T07:10:00Z");

	static final TransitionTableTestFactory.Fixtures<FollowUpTaskStatus, FollowUpTaskLifecycle.Event, FollowUpTaskLifecycle.Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public FollowUpTaskLifecycle.Context passingContext(
				Transition<FollowUpTaskStatus, FollowUpTaskLifecycle.Event, FollowUpTaskLifecycle.Context> row) {
			return FollowUpTaskLifecycle.Context.NONE;
		}

		@Override
		public Optional<FollowUpTaskLifecycle.Context> failingContext(
				Transition<FollowUpTaskStatus, FollowUpTaskLifecycle.Event, FollowUpTaskLifecycle.Context> row) {
			return Optional.empty();
		}

		/** Every actor is named by a UUID, as staff are. */
		@Override
		public Actor actor(ActorType type) {
			return new Actor(type, STAFF);
		}

		@Override
		public FollowUpTaskLifecycle.Context anyContext(FollowUpTaskStatus state, FollowUpTaskLifecycle.Event event) {
			return FollowUpTaskLifecycle.Context.NONE;
		}

	};

	@Autowired
	FollowUpTaskService service;

	@Autowired
	FollowUpTaskRepository tasks;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void tearDown() {
		this.jdbc.sql("DELETE FROM follow_up_tasks WHERE next_action = 'Example: table test'").update();
	}

	@TestFactory
	Stream<DynamicNode> theFollowUpTaskTable() {
		return TransitionTableTestFactory.forTable(FollowUpTaskLifecycle.TABLE, FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = taskIn(from);
				TransitionResult<FollowUpTaskStatus, FollowUpTaskLifecycle.Event> result = inEthiopia(() -> {
					FollowUpTaskEntity task = this.tasks.findById(id).orElseThrow();
					TransitionResult<FollowUpTaskStatus, FollowUpTaskLifecycle.Event> decided = FollowUpTaskService
						.decide(task, event, actor);
					this.service.store(task, decided, UUID.fromString(actor.id()),
							NOW, null);
					return decided;
				});
				FollowUpTaskEntity stored = inEthiopia(() -> this.tasks.findById(id).orElseThrow());
				assertThat(stored.getStatus()).isEqualTo(result.to());
				List<StatusHistoryEntry> entries = MarketScope.call(ETHIOPIA,
						() -> this.history.timeline(ETHIOPIA, FollowUpTaskLifecycle.RECORD_TYPE, id));
				assertThat(entries.getFirst().previousStatus()).isNull();
				assertThat(entries.getFirst().event()).isEqualTo(FollowUpTaskLifecycle.CREATED_EVENT);
				StatusHistoryEntry last = entries.getLast();
				assertThat(last.previousStatus()).isEqualTo(from.name());
				assertThat(last.newStatus()).isEqualTo(result.to().name());
				assertThat(last.reason()).isNull();
				return new TransitionResult<>(result.table(), result.from(), result.event(), result.to(), actor,
						result.sideEffects());
			})
			.tests();
	}

	/** A task in {@code status}, created as a staff user would (with its created history entry). */
	private UUID taskIn(FollowUpTaskStatus status) {
		UUID staff = UUID.fromString(STAFF);
		UUID id = inEthiopia(() -> this.service
			.insert(RecordRef.of("scheduling.occurrence", UuidV7.next()),
					new NewFollowUp("Example: table test", NOW.plusSeconds(3600), staff), staff, staff, null,
					"test-key-" + UuidV7.next(), NOW)
			.id());
		if (status == FollowUpTaskStatus.COMPLETED) {
			inEthiopia(() -> {
				FollowUpTaskEntity task = this.tasks.findById(id).orElseThrow();
				this.service.store(task,
						FollowUpTaskService.decide(task, FollowUpTaskLifecycle.Event.COMPLETE,
								Actor.staff(staff.toString())),
						staff, NOW, null);
				return task;
			});
		}
		return id;
	}

	private <T> T inEthiopia(java.util.function.Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> work.get()));
	}

}

package com.homeservice.api.shared.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.statemachine.SampleDoor.Context;
import com.homeservice.api.shared.statemachine.SampleDoor.Event;
import com.homeservice.api.shared.statemachine.SampleDoor.State;
import com.homeservice.api.shared.statemachine.TransitionRejectedException.Reason;

class TransitionTableTests {

	private static final TransitionTable<State, Event, Context> DOOR = SampleDoor.TABLE;

	@Test
	void anAllowedTransitionReturnsTheTargetStateAndItsSideEffects() {
		Actor customer = Actor.customer("customer-1");

		TransitionResult<State, Event> result = DOOR.apply(State.LOCKED, Event.UNLOCK, customer, Context.WITH_KEY);

		assertThat(result.table()).isEqualTo("sample.door");
		assertThat(result.from()).isEqualTo(State.LOCKED);
		assertThat(result.event()).isEqualTo(Event.UNLOCK);
		assertThat(result.to()).isEqualTo(State.CLOSED);
		assertThat(result.actor()).isEqualTo(customer);
		assertThat(result.sideEffects()).containsExactly(SampleDoor.NOTIFY_OWNER, SampleDoor.LOG_ACCESS);
	}

	@Test
	void anIllegalTransitionIsRejectedWithAClearError() {
		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> DOOR.apply(State.OPEN, Event.LOCK, Actor.staff("staff-1"), Context.WITH_KEY));

		assertThat(rejection.reason()).isEqualTo(Reason.NO_SUCH_TRANSITION);
		assertThat(rejection.table()).isEqualTo("sample.door");
		assertThat(rejection.state()).isEqualTo(State.OPEN);
		assertThat(rejection.event()).isEqualTo(Event.LOCK);
		assertThat(rejection.actorType()).isEqualTo(ActorType.STAFF);
		assertThat(rejection.guard()).isNull();
		assertThat(rejection).hasMessage(
				"sample.door: event LOCK is not allowed in state OPEN (no such row in the transition table)");
	}

	@Test
	void aDisallowedActorIsRejectedWithAClearError() {
		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> DOOR.apply(State.CLOSED, Event.LOCK, Actor.provider("provider-1"), Context.WITH_KEY));

		assertThat(rejection.reason()).isEqualTo(Reason.ACTOR_NOT_ALLOWED);
		assertThat(rejection).hasMessage(
				"sample.door: actor type PROVIDER may not apply event LOCK in state CLOSED (allowed actor types: [CUSTOMER, STAFF])");
	}

	@Test
	void aFailingGuardIsRejectedWithAClearError() {
		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> DOOR.apply(State.CLOSED, Event.LOCK, Actor.customer("customer-1"), Context.WITHOUT_KEY));

		assertThat(rejection.reason()).isEqualTo(Reason.GUARD_FAILED);
		assertThat(rejection.guard()).isEqualTo("has-key");
		assertThat(rejection)
			.hasMessage("sample.door: event LOCK in state CLOSED was refused because guard 'has-key' does not hold");
	}

	@Test
	void theErrorMessageNeverContainsTheActorsId() {
		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> DOOR.apply(State.CLOSED, Event.LOCK, Actor.provider("provider-secret-id"), Context.WITH_KEY));

		assertThat(rejection.getMessage()).doesNotContain("provider-secret-id");
	}

	@Test
	void guardsAreNotEvaluatedForDisallowedActors() {
		Guard<Object> exploding = Guard.of("must-not-run", context -> {
			throw new AssertionError("guard evaluated for a disallowed actor");
		});
		TransitionTable<State, Event, Object> table = TransitionTable
			.builder("sample.guarded", State.class, Event.class, Object.class)
			.transition(State.CLOSED, Event.LOCK, State.LOCKED)
			.allowedActors(ActorType.STAFF)
			.guard(exploding)
			.add()
			.build();

		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> table.apply(State.CLOSED, Event.LOCK, Actor.system("job"), new Object()));

		assertThat(rejection.reason()).isEqualTo(Reason.ACTOR_NOT_ALLOWED);
	}

	@Test
	void theTableIsIntrospectable() {
		assertThat(DOOR.name()).isEqualTo("sample.door");
		assertThat(DOOR.stateType()).isEqualTo(State.class);
		assertThat(DOOR.eventType()).isEqualTo(Event.class);
		assertThat(DOOR.contextType()).isEqualTo(Context.class);
		assertThat(DOOR.states()).containsExactly(State.values());
		assertThat(DOOR.events()).containsExactly(Event.values());
		assertThat(DOOR.transitions()).hasSize(4);
		assertThat(DOOR.transitionsFrom(State.CLOSED)).extracting(Transition::event)
			.containsExactly(Event.OPEN_DOOR, Event.LOCK);
		assertThat(DOOR.find(State.CLOSED, Event.LOCK)).hasValueSatisfying(row -> {
			assertThat(row.to()).isEqualTo(State.LOCKED);
			assertThat(row.guard().name()).isEqualTo("has-key");
			assertThat(row.isGuarded()).isTrue();
			assertThat(row.allowedActors()).containsExactly(ActorType.CUSTOMER, ActorType.STAFF);
			assertThat(row.disallowedActors()).containsExactly(ActorType.PROVIDER, ActorType.SYSTEM, ActorType.GATEWAY);
			assertThat(row.sideEffects()).containsExactly(SampleDoor.NOTIFY_OWNER);
		});
		assertThat(DOOR.find(State.OPEN, Event.LOCK)).isEmpty();
		assertThat(DOOR.undefinedPairs()).hasSize(8).contains(Map.entry(State.OPEN, Event.LOCK));
		assertThat(DOOR.terminalStates()).isEmpty();
	}

	@Test
	void statesWithoutOutgoingRowsAreTerminal() {
		TransitionTable<State, Event, Object> table = TransitionTable
			.builder("sample.one-way", State.class, Event.class, Object.class)
			.transition(State.OPEN, Event.CLOSE_DOOR, State.CLOSED)
			.allowedActors(ActorType.SYSTEM)
			.add()
			.build();

		assertThat(table.terminalStates()).containsExactly(State.CLOSED, State.LOCKED);
	}

	@Test
	void theTableRendersAsMarkdown() {
		assertThat(DOOR.toMarkdown()).isEqualTo("""
				| From | Event | Guard | To | Side effects | Allowed actors |
				|---|---|---|---|---|---|
				| CLOSED | OPEN_DOOR |  | OPEN |  | CUSTOMER, PROVIDER, STAFF |
				| OPEN | CLOSE_DOOR |  | CLOSED |  | CUSTOMER, PROVIDER, STAFF, SYSTEM |
				| CLOSED | LOCK | has-key | LOCKED | notify-owner | CUSTOMER, STAFF |
				| LOCKED | UNLOCK | has-key | CLOSED | notify-owner, log-access | CUSTOMER, STAFF |
				""");
	}

	@Test
	void twoRowsForTheSameStateAndEventAreRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> TransitionTable.builder("sample.ambiguous", State.class, Event.class, Object.class)
				.transition(State.CLOSED, Event.LOCK, State.LOCKED)
				.allowedActors(ActorType.STAFF)
				.add()
				.transition(State.CLOSED, Event.LOCK, State.OPEN)
				.allowedActors(ActorType.CUSTOMER)
				.add()
				.build())
			.withMessage("Transition table 'sample.ambiguous' has two rows for state CLOSED and event LOCK");
	}

	@Test
	void aRowWithoutAllowedActorsIsRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> TransitionTable.builder("sample.nobody", State.class, Event.class, Object.class)
				.transition(State.CLOSED, Event.LOCK, State.LOCKED)
				.add())
			.withMessage("Transition CLOSED --LOCK--> LOCKED must allow at least one actor type");
	}

	@Test
	void anEmptyTableIsRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> TransitionTable.builder("sample.empty", State.class, Event.class, Object.class).build());
	}

	@Test
	void namesAreChecked() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> TransitionTable.builder("Sample Door", State.class, Event.class, Object.class));
		assertThatIllegalArgumentException().isThrownBy(() -> Guard.of("Has Key", context -> true));
		assertThatIllegalArgumentException().isThrownBy(() -> Guard.of("none", context -> true));
		assertThatIllegalArgumentException().isThrownBy(() -> SideEffect.named("notifyOwner"));
		assertThatIllegalArgumentException().isThrownBy(() -> Actor.customer(" "));
	}

	@Test
	void theTableCannotBeChangedAfterItIsBuilt() {
		assertThat(DOOR.transitions()).isUnmodifiable();
		assertThat(DOOR.transitions().getFirst().allowedActors()).isUnmodifiable();
		assertThat(DOOR.transitions().getFirst().sideEffects()).isUnmodifiable();
	}

}

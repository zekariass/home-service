package com.homeservice.api.shared.statemachine;

import static com.homeservice.api.shared.statemachine.ActorType.CUSTOMER;
import static com.homeservice.api.shared.statemachine.ActorType.PROVIDER;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import java.util.Optional;

/**
 * A deliberately non-business sample state machine, a door, used to test the engine, the test
 * generator and the status history. It has an unguarded row, guarded rows, side effects, a
 * row every actor type but one may use, and pairs without a row.
 */
public final class SampleDoor {

	public enum State {

		OPEN, CLOSED, LOCKED

	}

	public enum Event {

		OPEN_DOOR, CLOSE_DOOR, LOCK, UNLOCK

	}

	/** Whether the actor holds the key. */
	public record Context(boolean hasKey) {

		public static final Context WITH_KEY = new Context(true);

		public static final Context WITHOUT_KEY = new Context(false);

	}

	public static final Guard<Context> HAS_KEY = Guard.of("has-key", Context::hasKey);

	public static final SideEffect NOTIFY_OWNER = SideEffect.named("notify-owner");

	public static final SideEffect LOG_ACCESS = SideEffect.named("log-access");

	public static final TransitionTable<State, Event, Context> TABLE = TransitionTable
		.builder("sample.door", State.class, Event.class, Context.class)
		.transition(State.CLOSED, Event.OPEN_DOOR, State.OPEN)
		.allowedActors(CUSTOMER, PROVIDER, STAFF)
		.add()
		.transition(State.OPEN, Event.CLOSE_DOOR, State.CLOSED)
		.allowedActors(CUSTOMER, PROVIDER, STAFF, SYSTEM)
		.add()
		.transition(State.CLOSED, Event.LOCK, State.LOCKED)
		.allowedActors(CUSTOMER, STAFF)
		.guard(HAS_KEY)
		.sideEffects(NOTIFY_OWNER)
		.add()
		.transition(State.LOCKED, Event.UNLOCK, State.CLOSED)
		.allowedActors(CUSTOMER, STAFF)
		.guard(HAS_KEY)
		.sideEffects(NOTIFY_OWNER, LOG_ACCESS)
		.add()
		.build();

	/** Fixtures for {@link TransitionTableTestFactory}: the key makes every guard pass. */
	public static final TransitionTableTestFactory.Fixtures<State, Event, Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public Context passingContext(Transition<State, Event, Context> row) {
			return Context.WITH_KEY;
		}

		@Override
		public Optional<Context> failingContext(Transition<State, Event, Context> row) {
			return Optional.of(Context.WITHOUT_KEY);
		}

		@Override
		public Context anyContext(State state, Event event) {
			return Context.WITH_KEY;
		}

	};

	private SampleDoor() {
	}

}

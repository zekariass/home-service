package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The outcome of one pipeline stage of one provider (provider.yaml, "Status domains", Q3): absent
 * until first recorded, then PASSED or FAILED, recorded again for a retake, a correction or a
 * re-verification. Staff record the stages; the system records APPLICATION and ACTIVATION, which
 * only ever pass. What the rows would guard (the provider's status, a verified document, a note)
 * is answered before the transition, with 409 or 422.
 */
public final class StageOutcomeLifecycle {

	/** The record type of stage records in the status history. */
	public static final String RECORD_TYPE = "provider.stage";

	public enum State {

		NOT_RECORDED, PASSED, FAILED;

		public static State of(StageOutcome outcome) {
			return (outcome == StageOutcome.PASSED) ? PASSED : FAILED;
		}

	}

	public enum Event {

		PASS, FAIL;

		public static Event of(StageOutcome outcome) {
			return (outcome == StageOutcome.PASSED) ? PASS : FAIL;
		}

	}

	public record Context() {

		public static final Context NONE = new Context();

	}

	public static final TransitionTable<State, Event, Context> TABLE = TransitionTable
		.builder("provider-stage-outcome", State.class, Event.class, Context.class)
		.transition(State.NOT_RECORDED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.add()
		.transition(State.NOT_RECORDED, Event.FAIL, State.FAILED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(State.FAILED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(State.PASSED, Event.FAIL, State.FAILED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(State.PASSED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF)
		.add()
		.build();

	private StageOutcomeLifecycle() {
	}

}

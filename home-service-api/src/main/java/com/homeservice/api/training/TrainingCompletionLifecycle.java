package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The module completion status domain (training.yaml, "Status domains"). Created COMPLETED by the
 * system; withdrawn by the system when the attempt or sign-off it rests on is voided. A later
 * completion of the module is a new record.
 */
public final class TrainingCompletionLifecycle {

	/** The record type of completions in the status history. */
	public static final String RECORD_TYPE = "training.completion";

	/** The event of a completion's first history entry. */
	public static final String COMPLETED_EVENT = "COMPLETE";

	public enum Event {

		WITHDRAW

	}

	/** No guard: the voiding that withdraws a completion checks its own. */
	public record Context() {

		public static final Context NONE = new Context();

	}

	public static final TransitionTable<TrainingCompletionStatus, Event, Context> TABLE = TransitionTable
		.builder("training-completion", TrainingCompletionStatus.class, Event.class, Context.class)
		.transition(TrainingCompletionStatus.COMPLETED, Event.WITHDRAW, TrainingCompletionStatus.WITHDRAWN)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.build();

	private TrainingCompletionLifecycle() {
	}

}

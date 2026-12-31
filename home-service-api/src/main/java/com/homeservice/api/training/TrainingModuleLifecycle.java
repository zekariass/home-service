package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The training module status domain (training.yaml, "Status domains"). Created DRAFT by staff.
 * Publishing makes a new version, from DRAFT or again from PUBLISHED; retiring is final. The
 * service checks the draft's completeness first and answers 422 with what is missing, so the
 * guard holds whenever the table is reached through it.
 * <p>
 * The retirement guard "no certification path level requires the module" arrives with the
 * certification paths (P1.T1b): until then no path exists, so nothing can require a module.
 */
public final class TrainingModuleLifecycle {

	/** The record type of training modules in the status history. */
	public static final String RECORD_TYPE = "training.module";

	/** The event of a module's first history entry. */
	public static final String CREATED_EVENT = "CREATE";

	public enum Event {

		PUBLISH, RETIRE

	}

	/** @param draftComplete the draft passes every publication check (training.yaml {@code publishAdminTrainingModule}) */
	public record Context(boolean draftComplete) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true);

	}

	public static final Guard<Context> DRAFT_COMPLETE = Guard.of("draft-complete", Context::draftComplete);

	public static final TransitionTable<TrainingModuleStatus, Event, Context> TABLE = TransitionTable
		.builder("training-module", TrainingModuleStatus.class, Event.class, Context.class)
		.transition(TrainingModuleStatus.DRAFT, Event.PUBLISH, TrainingModuleStatus.PUBLISHED)
		.allowedActors(ActorType.STAFF)
		.guard(DRAFT_COMPLETE)
		.add()
		.transition(TrainingModuleStatus.PUBLISHED, Event.PUBLISH, TrainingModuleStatus.PUBLISHED)
		.allowedActors(ActorType.STAFF)
		.guard(DRAFT_COMPLETE)
		.add()
		.transition(TrainingModuleStatus.DRAFT, Event.RETIRE, TrainingModuleStatus.RETIRED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(TrainingModuleStatus.PUBLISHED, Event.RETIRE, TrainingModuleStatus.RETIRED)
		.allowedActors(ActorType.STAFF)
		.add()
		.build();

	private TrainingModuleLifecycle() {
	}

}

package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The training module status domain (training.yaml, "Status domains"). Created DRAFT by staff.
 * Publishing makes a new version, from DRAFT or again from PUBLISHED; retiring is final. The
 * service checks the draft's completeness first and answers 422 with what is missing, so the
 * guard holds whenever the table is reached through it.
 * Retiring is refused while a certification path level requires the module (training.yaml
 * {@code requiredBy}): staff change the path first.
 */
public final class TrainingModuleLifecycle {

	/** The record type of training modules in the status history. */
	public static final String RECORD_TYPE = "training.module";

	/** The event of a module's first history entry. */
	public static final String CREATED_EVENT = "CREATE";

	public enum Event {

		PUBLISH, RETIRE

	}

	/**
	 * @param draftComplete the draft passes every publication check (training.yaml {@code publishAdminTrainingModule})
	 * @param notRequiredByPath no certification path level requires the module
	 */
	public record Context(boolean draftComplete, boolean notRequiredByPath) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true, true);

	}

	public static final Guard<Context> DRAFT_COMPLETE = Guard.of("draft-complete", Context::draftComplete);

	public static final Guard<Context> NOT_REQUIRED_BY_PATH = Guard.of("not-required-by-certification-path",
			Context::notRequiredByPath);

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
		.guard(NOT_REQUIRED_BY_PATH)
		.add()
		.transition(TrainingModuleStatus.PUBLISHED, Event.RETIRE, TrainingModuleStatus.RETIRED)
		.allowedActors(ActorType.STAFF)
		.guard(NOT_REQUIRED_BY_PATH)
		.add()
		.build();

	private TrainingModuleLifecycle() {
	}

}

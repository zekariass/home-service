package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The outcome of one pipeline stage of one provider (provider.yaml, "Status domains", Q3): absent
 * until first recorded, then PASSED or FAILED, recorded again for a retake, a correction or a
 * re-verification. Staff record the stages; the system records APPLICATION and ACTIVATION, which
 * only ever pass. The guards are checked first by the service, which answers with 403, 409 or 422;
 * the table keeps them so that no other path can skip them.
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

	/**
	 * @param recordOpen the provider is APPLICANT, ACTIVE or SUSPENDED
	 * @param accessCoversStage the caller's access covers the stage (the vetting permissions for
	 * POLICE_CLEARANCE and HEALTH_CHECK, and vetting processing enabled, Q27)
	 * @param documentVerified for passing a document stage: the document is the provider's VERIFIED
	 * document of the stage's kind; true for every other stage
	 */
	public record Context(boolean recordOpen, boolean accessCoversStage, boolean documentVerified) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true, true, true);

	}

	public static final Guard<Context> RECORDABLE = Guard.of("recordable",
			context -> context.recordOpen() && context.accessCoversStage());

	public static final Guard<Context> RECORDABLE_ON_VERIFIED_DOCUMENT = Guard.of("recordable-on-verified-document",
			context -> context.recordOpen() && context.accessCoversStage() && context.documentVerified());

	/** Every outcome can change what the provider is eligible for. */
	public static final SideEffect PUBLISH_ELIGIBILITY_CHANGED = SideEffect.named("publish-eligibility-changed");

	public static final TransitionTable<State, Event, Context> TABLE = TransitionTable
		.builder("provider-stage-outcome", State.class, Event.class, Context.class)
		.transition(State.NOT_RECORDED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.guard(RECORDABLE_ON_VERIFIED_DOCUMENT)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.transition(State.NOT_RECORDED, Event.FAIL, State.FAILED)
		.allowedActors(ActorType.STAFF)
		.guard(RECORDABLE)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.transition(State.FAILED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF)
		.guard(RECORDABLE_ON_VERIFIED_DOCUMENT)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.transition(State.PASSED, Event.FAIL, State.FAILED)
		.allowedActors(ActorType.STAFF)
		.guard(RECORDABLE)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.transition(State.PASSED, Event.PASS, State.PASSED)
		.allowedActors(ActorType.STAFF)
		.guard(RECORDABLE_ON_VERIFIED_DOCUMENT)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.build();

	private StageOutcomeLifecycle() {
	}

}

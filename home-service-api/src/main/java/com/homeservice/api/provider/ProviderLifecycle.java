package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The provider status domain (provider.yaml, "Status domains", Q2). Only staff change a status.
 * Activation is guarded by its requirements; the service checks them first and answers 422 with
 * what is missing, and the guard keeps any other path from skipping them. Activating more
 * categories of an ACTIVE provider is not a status transition. Every side effect is run by
 * {@code ProviderTransitions} from the result.
 */
public final class ProviderLifecycle {

	/** The record type of provider records in the status history. */
	public static final String RECORD_TYPE = "provider.provider";

	public enum Event {

		ACTIVATE, CLOSE_APPLICATION, SUSPEND, REINSTATE, OFFBOARD

	}

	/**
	 * @param activationRequirementsMet every category being activated has SCREENING_CALL and the
	 * checks of its risk tiers satisfied, a skill of the category, and requirement sets for its tiers
	 */
	public record Context(boolean activationRequirementsMet) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true);

	}

	public static final Guard<Context> ACTIVATION_REQUIREMENTS_MET = Guard.of("activation-requirements-met",
			Context::activationRequirementsMet);

	/** Offboarding and closing an application (provider.yaml, "Status domains"). */
	public static final SideEffect END_RECORD = SideEffect.named("withdraw-open-documents-and-cancel-document-timers");

	/**
	 * Offboarding and closing an application also cancel the record's REQUESTED leave and its
	 * APPROVED leave that has not started (provider.yaml, "Status domains").
	 */
	public static final SideEffect CANCEL_OPEN_LEAVE = SideEffect.named("cancel-open-leave");

	/** Activation records ACTIVATION as PASSED by the system. */
	public static final SideEffect PASS_ACTIVATION_STAGE = SideEffect.named("pass-activation-stage");

	/** Every status change publishes {@link ProviderStatusChanged}. */
	public static final SideEffect PUBLISH_STATUS_CHANGED = SideEffect.named("publish-status-changed");

	public static final TransitionTable<ProviderStatus, Event, Context> TABLE = TransitionTable
		.builder("provider-status", ProviderStatus.class, Event.class, Context.class)
		.transition(ProviderStatus.APPLICANT, Event.ACTIVATE, ProviderStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.guard(ACTIVATION_REQUIREMENTS_MET)
		.sideEffects(PASS_ACTIVATION_STAGE, PUBLISH_STATUS_CHANGED)
		.add()
		.transition(ProviderStatus.APPLICANT, Event.CLOSE_APPLICATION, ProviderStatus.APPLICATION_CLOSED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD, CANCEL_OPEN_LEAVE, PUBLISH_STATUS_CHANGED)
		.add()
		.transition(ProviderStatus.ACTIVE, Event.SUSPEND, ProviderStatus.SUSPENDED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(PUBLISH_STATUS_CHANGED)
		.add()
		.transition(ProviderStatus.SUSPENDED, Event.REINSTATE, ProviderStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.sideEffects(PUBLISH_STATUS_CHANGED)
		.add()
		.transition(ProviderStatus.ACTIVE, Event.OFFBOARD, ProviderStatus.OFFBOARDED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD, CANCEL_OPEN_LEAVE, PUBLISH_STATUS_CHANGED)
		.add()
		.transition(ProviderStatus.SUSPENDED, Event.OFFBOARD, ProviderStatus.OFFBOARDED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD, CANCEL_OPEN_LEAVE, PUBLISH_STATUS_CHANGED)
		.add()
		.build();

	private ProviderLifecycle() {
	}

}

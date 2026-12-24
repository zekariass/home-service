package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The provider status domain (provider.yaml, "Status domains", Q2). Only staff change a status;
 * the activation requirements are checked before the transition, and answered with 422 when they
 * are not met. Activating more categories of an ACTIVE provider is not a status transition.
 */
public final class ProviderLifecycle {

	/** The record type of provider records in the status history. */
	public static final String RECORD_TYPE = "provider.provider";

	public enum Event {

		ACTIVATE, CLOSE_APPLICATION, SUSPEND, REINSTATE, OFFBOARD

	}

	/** The provider status table has no guards: what it would check is answered before, with 422. */
	public record Context() {

		public static final Context NONE = new Context();

	}

	/** The side effect of offboarding and closing an application (provider.yaml, "Status domains"). */
	public static final SideEffect END_RECORD = SideEffect.named("withdraw-open-documents-and-cancel-document-timers");

	public static final TransitionTable<ProviderStatus, Event, Context> TABLE = TransitionTable
		.builder("provider-status", ProviderStatus.class, Event.class, Context.class)
		.transition(ProviderStatus.APPLICANT, Event.ACTIVATE, ProviderStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(ProviderStatus.APPLICANT, Event.CLOSE_APPLICATION, ProviderStatus.APPLICATION_CLOSED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD)
		.add()
		.transition(ProviderStatus.ACTIVE, Event.SUSPEND, ProviderStatus.SUSPENDED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(ProviderStatus.SUSPENDED, Event.REINSTATE, ProviderStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(ProviderStatus.ACTIVE, Event.OFFBOARD, ProviderStatus.OFFBOARDED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD)
		.add()
		.transition(ProviderStatus.SUSPENDED, Event.OFFBOARD, ProviderStatus.OFFBOARDED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(END_RECORD)
		.add()
		.build();

	private ProviderLifecycle() {
	}

}

package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The practical sign-off status domain (training.yaml, "Status domains"). Created RECORDED by its
 * trainer ({@code recordAdminPracticalSignOff}); voided by staff when it was recorded in error
 * (with a reason, which the service stores first), unless an ACTIVE certification award rests on
 * the completion that rests on it. A completion resting on a voided sign-off is withdrawn.
 */
public final class PracticalSignOffLifecycle {

	/** The record type of practical sign-offs in the status history. */
	public static final String RECORD_TYPE = "training.practical-sign-off";

	/** The event of a sign-off's first history entry. */
	public static final String RECORDED_EVENT = "RECORD";

	public enum Event {

		VOID

	}

	/** @param noActiveAward no ACTIVE certification award rests on a completion that rests on the sign-off */
	public record Context(boolean noActiveAward) {

	}

	public static final Guard<Context> NO_ACTIVE_AWARD = Guard.of("no-active-award", Context::noActiveAward);

	/** The completion resting on the sign-off is withdrawn. */
	public static final SideEffect WITHDRAW_COMPLETION = SideEffect.named("withdraw-completion");

	public static final TransitionTable<PracticalSignOffStatus, Event, Context> TABLE = TransitionTable
		.builder("training-practical-sign-off", PracticalSignOffStatus.class, Event.class, Context.class)
		.transition(PracticalSignOffStatus.RECORDED, Event.VOID, PracticalSignOffStatus.VOIDED)
		.allowedActors(ActorType.STAFF)
		.guard(NO_ACTIVE_AWARD)
		.sideEffects(WITHDRAW_COMPLETION)
		.add()
		.build();

	private PracticalSignOffLifecycle() {
	}

}

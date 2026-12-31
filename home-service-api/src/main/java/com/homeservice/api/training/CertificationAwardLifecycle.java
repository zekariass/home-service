package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The certification award status domain (training.yaml, "Status domains"). Created ACTIVE by the
 * system when a provider's completions first meet a level of a certification path; revoked by
 * staff with a reason; expired by the system at the start of the day after its {@code expiresOn}
 * (timer {@code training.certification-expiry:<awardId>}), only when it has one. REVOKED and
 * EXPIRED are final. Either end lowers the provider's level to their remaining ACTIVE awards.
 */
public final class CertificationAwardLifecycle {

	/** The record type of certification awards in the status history. */
	public static final String RECORD_TYPE = "training.certification-award";

	/** The event of an award's first history entry. */
	public static final String AWARDED_EVENT = "AWARD";

	public enum Event {

		REVOKE, EXPIRE

	}

	/** @param expiryReached the server's clock has reached the start of the day after {@code expiresOn} */
	public record Context(boolean expiryReached) {

	}

	public static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached", Context::expiryReached);

	/** The award's expiry timer is no longer needed. */
	public static final SideEffect CANCEL_EXPIRY_TIMER = SideEffect.named("cancel-expiry-timer");

	/** The provider's level for the skill is lowered to their remaining ACTIVE awards, if above. */
	public static final SideEffect SET_PROVIDER_LEVEL = SideEffect.named("set-provider-level");

	public static final TransitionTable<CertificationAwardStatus, Event, Context> TABLE = TransitionTable
		.builder("training-certification-award", CertificationAwardStatus.class, Event.class, Context.class)
		.transition(CertificationAwardStatus.ACTIVE, Event.REVOKE, CertificationAwardStatus.REVOKED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(CANCEL_EXPIRY_TIMER, SET_PROVIDER_LEVEL)
		.add()
		.transition(CertificationAwardStatus.ACTIVE, Event.EXPIRE, CertificationAwardStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.sideEffects(SET_PROVIDER_LEVEL)
		.add()
		.build();

	private CertificationAwardLifecycle() {
	}

}

package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The certification award status domain (training.yaml, "Status domains"). Created ACTIVE by the
 * system when a provider's completions first meet a level of a certification path; revoked by
 * staff with a reason; expired by the system at the start of the day after its {@code expiresOn}
 * (timer {@code training.certification-expiry:<awardId>}), only when it has one; and expired by
 * the system at the end of a path change's grace period when a module the change added is still
 * required for the level and not completed (Q14, timer
 * {@code training.certification-grace:<awardId>:<pathVersion>}). REVOKED and EXPIRED are final.
 * Either end lowers the provider's level to their remaining ACTIVE awards. A revocation or an
 * expiry also cancels the award's grace timers; one that ends a grace period leaves the others,
 * which find the award ended and do nothing.
 */
public final class CertificationAwardLifecycle {

	/** The record type of certification awards in the status history. */
	public static final String RECORD_TYPE = "training.certification-award";

	/** The event of an award's first history entry. */
	public static final String AWARDED_EVENT = "AWARD";

	public enum Event {

		REVOKE, EXPIRE, GRACE_END

	}

	/**
	 * @param expiryReached the server's clock has reached the start of the day after {@code expiresOn}
	 * @param gracePeriodEndedUnmet the server's clock has reached a grace period's deadline, and a
	 * module its path change added is still required for the award's level and not COMPLETED by the
	 * provider (Q14)
	 */
	public record Context(boolean expiryReached, boolean gracePeriodEndedUnmet) {

		public Context(boolean expiryReached) {
			this(expiryReached, false);
		}

	}

	public static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached", Context::expiryReached);

	public static final Guard<Context> GRACE_PERIOD_ENDED_UNMET = Guard.of("grace-period-ended-unmet",
			Context::gracePeriodEndedUnmet);

	/** The award's expiry timer is no longer needed. */
	public static final SideEffect CANCEL_EXPIRY_TIMER = SideEffect.named("cancel-expiry-timer");

	/** The award's grace timers (Q14) are no longer needed. */
	public static final SideEffect CANCEL_GRACE_TIMERS = SideEffect.named("cancel-grace-timers");

	/** The provider's level for the skill is lowered to their remaining ACTIVE awards, if above. */
	public static final SideEffect SET_PROVIDER_LEVEL = SideEffect.named("set-provider-level");

	public static final TransitionTable<CertificationAwardStatus, Event, Context> TABLE = TransitionTable
		.builder("training-certification-award", CertificationAwardStatus.class, Event.class, Context.class)
		.transition(CertificationAwardStatus.ACTIVE, Event.REVOKE, CertificationAwardStatus.REVOKED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(CANCEL_EXPIRY_TIMER, CANCEL_GRACE_TIMERS, SET_PROVIDER_LEVEL)
		.add()
		.transition(CertificationAwardStatus.ACTIVE, Event.EXPIRE, CertificationAwardStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.sideEffects(CANCEL_GRACE_TIMERS, SET_PROVIDER_LEVEL)
		.add()
		.transition(CertificationAwardStatus.ACTIVE, Event.GRACE_END, CertificationAwardStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(GRACE_PERIOD_ENDED_UNMET)
		.sideEffects(CANCEL_EXPIRY_TIMER, SET_PROVIDER_LEVEL)
		.add()
		.build();

	private CertificationAwardLifecycle() {
	}

}

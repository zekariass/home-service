package com.homeservice.api.promotions;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The service credit grant status domain (promotions.yaml, STATE MACHINES). Created ACTIVE (a
 * system grant, or goodwill at or below {@code goodwillApprovalThreshold}) or PENDING_APPROVAL
 * (goodwill above it). A checker who is not the maker approves or rejects a pending grant; a grant
 * is used up when nothing remains, expires at its {@code expiresAt}, or is revoked by staff. There
 * is no row from EXHAUSTED: nothing remains to revoke or forfeit. EXHAUSTED -replenish-> ACTIVE
 * ("if ever allowed") has no row either: no path gives a spent part back to the same grant, since
 * Q12's restores create new grants.
 */
public final class ServiceCreditGrantLifecycle {

	/** The record type of grants in the status history. */
	public static final String RECORD_TYPE = "promotions.service-credit-grant";

	/** The event of an ACTIVE grant's first history entry. */
	public static final String GRANT_EVENT = "GRANT";

	/** The event of a pending goodwill grant's first history entry. */
	public static final String REQUEST_EVENT = "REQUEST";

	public enum Event {

		APPROVE, REJECT, USE_UP, EXPIRE, REVOKE

	}

	/**
	 * @param expiryReached the server's clock is at or after the grant's {@code expiresAt}
	 * @param nothingRemains the grant's {@code remaining} is zero
	 */
	public record Context(boolean expiryReached, boolean nothingRemains) {

	}

	public static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached", Context::expiryReached);

	public static final Guard<Context> NOTHING_REMAINS = Guard.of("nothing-remains", Context::nothingRemains);

	/** The grant's expiry (and reminder) timers are scheduled, counted from the approval. */
	public static final SideEffect SCHEDULE_EXPIRY = SideEffect.named("schedule-expiry");

	/** The HELD discounts that reserve the grant are released first, in the same transaction. */
	public static final SideEffect RELEASE_HOLDS = SideEffect.named("release-holds");

	public static final TransitionTable<ServiceCreditGrantStatus, Event, Context> TABLE = TransitionTable
		.builder("promotions-service-credit-grant", ServiceCreditGrantStatus.class, Event.class, Context.class)
		.transition(ServiceCreditGrantStatus.PENDING_APPROVAL, Event.APPROVE, ServiceCreditGrantStatus.ACTIVE)
		.allowedActors(ActorType.STAFF)
		.sideEffects(SCHEDULE_EXPIRY)
		.add()
		.transition(ServiceCreditGrantStatus.PENDING_APPROVAL, Event.REJECT, ServiceCreditGrantStatus.REJECTED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(ServiceCreditGrantStatus.ACTIVE, Event.USE_UP, ServiceCreditGrantStatus.EXHAUSTED)
		.allowedActors(ActorType.SYSTEM)
		.guard(NOTHING_REMAINS)
		.add()
		.transition(ServiceCreditGrantStatus.ACTIVE, Event.EXPIRE, ServiceCreditGrantStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.sideEffects(RELEASE_HOLDS)
		.add()
		.transition(ServiceCreditGrantStatus.ACTIVE, Event.REVOKE, ServiceCreditGrantStatus.REVOKED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(RELEASE_HOLDS)
		.add()
		.build();

	private ServiceCreditGrantLifecycle() {
	}

}

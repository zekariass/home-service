package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.ProviderHoldStatus.ACTIVE;
import static com.homeservice.api.assignment.ProviderHoldStatus.CONVERTED;
import static com.homeservice.api.assignment.ProviderHoldStatus.EXPIRED;
import static com.homeservice.api.assignment.ProviderHoldStatus.RELEASED;

import java.time.Instant;
import java.util.Objects;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The hold's transition table (Design §8.5, §8.6; assignment.yaml STATUS DOMAINS "Hold"). A hold is
 * placed ACTIVE ({@code StatusChange.created}); every row is the system's, the assignment module
 * reacting to booking's call, a timer, the provider lock's lazy expiry or (P1.C1b) its own
 * assignments.
 * <pre>
 * | From   | Event   | Guard           | To        | Actors |
 * | ACTIVE | RELEASE |                 | RELEASED  | SYSTEM |
 * | ACTIVE | EXPIRE  | expiry-reached  | EXPIRED   | SYSTEM |
 * | ACTIVE | CONVERT | before-expiry   | CONVERTED | SYSTEM |
 * </pre>
 * RELEASED, EXPIRED and CONVERTED are final. Ending a hold never cancels its expiry timer (HOLDS):
 * the timer's handler finds the hold no longer ACTIVE and does nothing.
 */
final class HoldLifecycle {

	static final String RECORD_TYPE = "assignment.hold";

	/**
	 * What the guards read.
	 * @param now the current time, from the injected clock
	 * @param expiresAt the hold's expiry
	 */
	record Context(Instant now, Instant expiresAt) {

		Context {
			Objects.requireNonNull(now, "now");
			Objects.requireNonNull(expiresAt, "expiresAt");
		}

	}

	/** The hold's {@code expiresAt} has been reached: the timer or a lazy expiry may end it. */
	static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached",
			context -> !context.now().isBefore(context.expiresAt()));

	/** The hold has not expired: only then can it become an offer or a commitment. */
	static final Guard<Context> BEFORE_EXPIRY = Guard.of("before-expiry",
			context -> context.now().isBefore(context.expiresAt()));

	static final TransitionTable<ProviderHoldStatus, HoldEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, ProviderHoldStatus.class, HoldEvent.class, Context.class)
		.transition(ACTIVE, HoldEvent.RELEASE, RELEASED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(ACTIVE, HoldEvent.EXPIRE, EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.add()
		.transition(ACTIVE, HoldEvent.CONVERT, CONVERTED)
		.allowedActors(ActorType.SYSTEM)
		.guard(BEFORE_EXPIRY)
		.add()
		.build();

	private HoldLifecycle() {
	}

}

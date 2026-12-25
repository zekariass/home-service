package com.homeservice.api.billing;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payment link's transition table (contract {@code billing.yaml}, {@code PaymentLinkStatus}).
 * <pre>
 * | From   | Event  | To      | Actors |
 * | ACTIVE | EXPIRE | EXPIRED | SYSTEM |
 * | ACTIVE | REVOKE | REVOKED | STAFF  |
 * </pre>
 * {@code EXPIRE} is applied by the link's expiry timer. A paid invoice does not change its links'
 * status: they show the paid checkout until they expire.
 */
final class PaymentLinkLifecycle {

	/** No guard reads anything. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<PaymentLinkStatus, PaymentLinkEvent, Context> TABLE = TransitionTable
		.builder("billing.payment-link", PaymentLinkStatus.class, PaymentLinkEvent.class, Context.class)
		.transition(PaymentLinkStatus.ACTIVE, PaymentLinkEvent.EXPIRE, PaymentLinkStatus.EXPIRED)
		.allowedActors(SYSTEM)
		.add()
		.transition(PaymentLinkStatus.ACTIVE, PaymentLinkEvent.REVOKE, PaymentLinkStatus.REVOKED)
		.allowedActors(STAFF)
		.add()
		.build();

	private PaymentLinkLifecycle() {
	}

}

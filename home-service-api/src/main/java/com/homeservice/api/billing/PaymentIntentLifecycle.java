package com.homeservice.api.billing;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payment intent's transition table (Design §8.5, §10.1).
 * <pre>
 * | From                     | Event             | To                 | Side effects                                          | Actors  |
 * | OPEN, EXPIRED, CANCELLED | PAY               | PAID               | cancel-expiry, post-payment-received, allocate-payment | GATEWAY |
 * | OPEN                     | EXPIRE            | EXPIRED            |                                                       | SYSTEM  |
 * | OPEN                     | CANCEL            | CANCELLED          |                                                       | SYSTEM  |
 * | PAID          | ALLOCATE          | ALLOCATED          |                                                          | SYSTEM  |
 * | PAID          | REFUSE_ALLOCATION | ALLOCATION_REFUSED |                                                          | SYSTEM  |
 * </pre>
 * {@code PAY} is applied only together with an attempt's {@code CONFIRM_SUCCESS}, which needs the
 * gateway's server-side confirmation. {@code EXPIRED -> PAID} exists because a payment the customer
 * completed before the expiry can be confirmed after it (a late webhook or a slow mobile-money
 * approval): money the gateway collected is never ignored. {@code CANCELLED -> PAID} likewise: a
 * checkout cancels an intent whose invoice no longer owes what it pays (credited, voided, paid
 * another way) and raises a new one, but an attempt of the cancelled intent may still be approved;
 * billing then refuses the allocation, for finance (contract {@code billing.yaml}, Q7). Cancelling
 * leaves the expiry timer, which does nothing for an intent that is not open.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open questions 2 and 7): how long an intent lives, whether an
 * expired intent should refuse a late success instead (and refund it), and what finance does with
 * an intent whose allocation billing refused are not decided.
 */
final class PaymentIntentLifecycle {

	/** No guard reads anything yet. */
	record Context() {

		static final Context NONE = new Context();

	}

	/** Cancel the intent's expiry timer. */
	static final SideEffect CANCEL_EXPIRY = SideEffect.named("cancel-expiry");

	/** Post {@code payment-received} to the ledger. */
	static final SideEffect POST_PAYMENT_RECEIVED = SideEffect.named("post-payment-received");

	/** Allocate the payment to the intent's invoices, after commit ({@link PaymentSucceeded}). */
	static final SideEffect ALLOCATE_PAYMENT = SideEffect.named("allocate-payment");

	static final TransitionTable<PaymentIntentStatus, PaymentIntentEvent, Context> TABLE = TransitionTable
		.builder("billing.payment-intent", PaymentIntentStatus.class, PaymentIntentEvent.class, Context.class)
		.transition(PaymentIntentStatus.OPEN, PaymentIntentEvent.PAY, PaymentIntentStatus.PAID)
		.allowedActors(GATEWAY)
		.sideEffects(CANCEL_EXPIRY, POST_PAYMENT_RECEIVED, ALLOCATE_PAYMENT)
		.add()
		.transition(PaymentIntentStatus.EXPIRED, PaymentIntentEvent.PAY, PaymentIntentStatus.PAID)
		.allowedActors(GATEWAY)
		.sideEffects(CANCEL_EXPIRY, POST_PAYMENT_RECEIVED, ALLOCATE_PAYMENT)
		.add()
		.transition(PaymentIntentStatus.CANCELLED, PaymentIntentEvent.PAY, PaymentIntentStatus.PAID)
		.allowedActors(GATEWAY)
		.sideEffects(CANCEL_EXPIRY, POST_PAYMENT_RECEIVED, ALLOCATE_PAYMENT)
		.add()
		.transition(PaymentIntentStatus.OPEN, PaymentIntentEvent.EXPIRE, PaymentIntentStatus.EXPIRED)
		.allowedActors(SYSTEM)
		.add()
		.transition(PaymentIntentStatus.OPEN, PaymentIntentEvent.CANCEL, PaymentIntentStatus.CANCELLED)
		.allowedActors(SYSTEM)
		.add()
		.transition(PaymentIntentStatus.PAID, PaymentIntentEvent.ALLOCATE, PaymentIntentStatus.ALLOCATED)
		.allowedActors(SYSTEM)
		.add()
		.transition(PaymentIntentStatus.PAID, PaymentIntentEvent.REFUSE_ALLOCATION,
				PaymentIntentStatus.ALLOCATION_REFUSED)
		.allowedActors(SYSTEM)
		.add()
		.build();

	private PaymentIntentLifecycle() {
	}

}

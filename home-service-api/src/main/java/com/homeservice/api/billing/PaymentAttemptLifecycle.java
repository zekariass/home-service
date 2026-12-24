package com.homeservice.api.billing;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payment attempt's transition table (Design §8.5, §10.1, §10.5).
 * <pre>
 * | From                     | Event                     | Guard            | To        | Side effects      | Actors  |
 * | CREATED                  | DISPATCH                  |                  | PENDING   |                   | SYSTEM  |
 * | CREATED                  | REFUSE_DISPATCH           |                  | FAILED    |                   | SYSTEM  |
 * | CREATED, PENDING, FAILED | CONFIRM_SUCCESS           | intent-not-paid  | SUCCEEDED | pay-intent        | GATEWAY |
 * | CREATED, PENDING, FAILED | CONFIRM_DUPLICATE_SUCCESS | intent-paid      | DUPLICATE | report-duplicate  | GATEWAY |
 * | CREATED, PENDING         | CONFIRM_FAILURE           |                  | FAILED    |                   | GATEWAY |
 * </pre>
 * Only the {@code GATEWAY} actor confirms, and the payment core applies a confirmation only from
 * the gateway's server-side verify answer (after a signature-checked webhook or the customer's
 * return): never from a client redirect (Design §10.1 step 5). Confirmations start from
 * {@code CREATED} too, because the gateway may confirm before its answer to the start request was
 * recorded. A confirmed success after a failure still counts: the gateway collected the money.
 * <p>
 * <b>One success per intent</b> (Design §10.5): the guards read whether the intent, locked, is
 * already paid, so the second success becomes {@code DUPLICATE}; and the database's partial unique
 * index refuses a second {@code SUCCEEDED} row even if the locking were bypassed.
 */
final class PaymentAttemptLifecycle {

	/**
	 * What the guards read.
	 * @param intentPaid whether another attempt of the intent has already succeeded
	 */
	record Context(boolean intentPaid) {

		static final Context NONE = new Context(false);

	}

	static final Guard<Context> INTENT_NOT_PAID = Guard.of("intent-not-paid", context -> !context.intentPaid());

	static final Guard<Context> INTENT_PAID = Guard.of("intent-paid", Context::intentPaid);

	/** Pay the intent (its {@code PAY} row). */
	static final SideEffect PAY_INTENT = SideEffect.named("pay-intent");

	/** Report the second success ({@link DuplicatePaymentCaptured}). */
	static final SideEffect REPORT_DUPLICATE = SideEffect.named("report-duplicate");

	static final TransitionTable<PaymentAttemptStatus, PaymentAttemptEvent, Context> TABLE;

	static {
		TransitionTable.Builder<PaymentAttemptStatus, PaymentAttemptEvent, Context> builder = TransitionTable
			.builder("billing.payment-attempt", PaymentAttemptStatus.class, PaymentAttemptEvent.class, Context.class)
			.transition(PaymentAttemptStatus.CREATED, PaymentAttemptEvent.DISPATCH, PaymentAttemptStatus.PENDING)
			.allowedActors(SYSTEM)
			.add()
			.transition(PaymentAttemptStatus.CREATED, PaymentAttemptEvent.REFUSE_DISPATCH, PaymentAttemptStatus.FAILED)
			.allowedActors(SYSTEM)
			.add();
		for (PaymentAttemptStatus from : new PaymentAttemptStatus[] { PaymentAttemptStatus.CREATED,
				PaymentAttemptStatus.PENDING, PaymentAttemptStatus.FAILED }) {
			builder = builder.transition(from, PaymentAttemptEvent.CONFIRM_SUCCESS, PaymentAttemptStatus.SUCCEEDED)
				.allowedActors(GATEWAY)
				.guard(INTENT_NOT_PAID)
				.sideEffects(PAY_INTENT)
				.add()
				.transition(from, PaymentAttemptEvent.CONFIRM_DUPLICATE_SUCCESS, PaymentAttemptStatus.DUPLICATE)
				.allowedActors(GATEWAY)
				.guard(INTENT_PAID)
				.sideEffects(REPORT_DUPLICATE)
				.add();
		}
		for (PaymentAttemptStatus from : new PaymentAttemptStatus[] { PaymentAttemptStatus.CREATED,
				PaymentAttemptStatus.PENDING }) {
			builder = builder.transition(from, PaymentAttemptEvent.CONFIRM_FAILURE, PaymentAttemptStatus.FAILED)
				.allowedActors(GATEWAY)
				.add();
		}
		TABLE = builder.build();
	}

	private PaymentAttemptLifecycle() {
	}

}

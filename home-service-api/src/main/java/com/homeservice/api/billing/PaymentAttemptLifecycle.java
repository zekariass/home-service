package com.homeservice.api.billing;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payment attempt's transition table (Design §8.5, §10.1, §10.5).
 * <pre>
 * | From                              | Event                     | Guard                 | To        | Side effects     | Actors  |
 * | CREATED                           | DISPATCH                  |                       | PENDING   |                  | SYSTEM  |
 * | CREATED                           | REFUSE_DISPATCH           |                       | FAILED    |                  | SYSTEM  |
 * | CREATED, PENDING, FAILED, EXPIRED | CONFIRM_SUCCESS           | not-settled           | SUCCEEDED | pay-intent       | GATEWAY |
 * | CREATED, PENDING, FAILED, EXPIRED | CONFIRM_DUPLICATE_SUCCESS | already-settled       | DUPLICATE | report-duplicate | GATEWAY |
 * | CREATED, PENDING                  | CONFIRM_FAILURE           |                       | FAILED    |                  | GATEWAY |
 * | CREATED, PENDING                  | CONFIRM_NOT_FOUND         | not-found-after-grace | EXPIRED   |                  | SYSTEM  |
 * </pre>
 * {@code CONFIRM_NOT_FOUND} (contract {@code billing.yaml}, "confirm-not-found") ends an attempt
 * the gateway still has no record of on the verify timer's last try, which runs no earlier than the
 * end of the customer's countdown (or the start, without one) plus
 * {@code home-service.payments.checkout.attempt-not-found-grace} (ILLUSTRATIVE): its start never
 * reached the gateway, so it can never be paid, and without this row it would keep the checkout in
 * progress for ever. The guard reads whether that time has passed and the gateway answered
 * {@code NOT_FOUND}; any other answer on the last try leaves the attempt as it is.
 * Only the {@code GATEWAY} actor confirms, and the payment core applies a confirmation only from
 * the gateway's server-side verify answer (after a signature-checked webhook or the customer's
 * return): never from a client redirect (Design §10.1 step 5). Confirmations start from
 * {@code CREATED} too, because the gateway may confirm before its answer to the start request was
 * recorded. A confirmed success after a failure still counts: the gateway collected the money.
 * <p>
 * <b>One success per intent</b> (Design §10.5): the guards read whether what the attempt pays is
 * already settled: the intent, locked, is paid, or its invoices were paid another way (through
 * another intent, or by finance) since it was raised. The second success then becomes
 * {@code DUPLICATE}, for a refund; and the database's partial unique index refuses a second
 * {@code SUCCEEDED} row even if the locking were bypassed.
 */
final class PaymentAttemptLifecycle {

	/**
	 * What the guards read.
	 * @param alreadySettled whether what the attempt pays is settled already: another attempt of the
	 * intent succeeded, or the intent's invoices were paid another way
	 * @param notFoundAfterGrace whether the gateway answered {@code NOT_FOUND} on the verify timer's
	 * last try, after the grace period
	 */
	record Context(boolean alreadySettled, boolean notFoundAfterGrace) {

		static final Context NONE = new Context(false, false);

		Context(boolean alreadySettled) {
			this(alreadySettled, false);
		}

	}

	static final Guard<Context> NOT_SETTLED = Guard.of("not-settled", context -> !context.alreadySettled());

	static final Guard<Context> ALREADY_SETTLED = Guard.of("already-settled", Context::alreadySettled);

	static final Guard<Context> NOT_FOUND_AFTER_GRACE = Guard.of("not-found-after-grace",
			Context::notFoundAfterGrace);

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
				PaymentAttemptStatus.PENDING, PaymentAttemptStatus.FAILED, PaymentAttemptStatus.EXPIRED }) {
			builder = builder.transition(from, PaymentAttemptEvent.CONFIRM_SUCCESS, PaymentAttemptStatus.SUCCEEDED)
				.allowedActors(GATEWAY)
				.guard(NOT_SETTLED)
				.sideEffects(PAY_INTENT)
				.add()
				.transition(from, PaymentAttemptEvent.CONFIRM_DUPLICATE_SUCCESS, PaymentAttemptStatus.DUPLICATE)
				.allowedActors(GATEWAY)
				.guard(ALREADY_SETTLED)
				.sideEffects(REPORT_DUPLICATE)
				.add();
		}
		for (PaymentAttemptStatus from : new PaymentAttemptStatus[] { PaymentAttemptStatus.CREATED,
				PaymentAttemptStatus.PENDING }) {
			builder = builder.transition(from, PaymentAttemptEvent.CONFIRM_FAILURE, PaymentAttemptStatus.FAILED)
				.allowedActors(GATEWAY)
				.add()
				.transition(from, PaymentAttemptEvent.CONFIRM_NOT_FOUND, PaymentAttemptStatus.EXPIRED)
				.allowedActors(SYSTEM)
				.guard(NOT_FOUND_AFTER_GRACE)
				.add();
		}
		TABLE = builder.build();
	}

	private PaymentAttemptLifecycle() {
	}

}

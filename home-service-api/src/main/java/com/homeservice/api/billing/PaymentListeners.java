package com.homeservice.api.billing;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import com.homeservice.api.billing.payment.PaymentVerificationRequested;

/**
 * The payment core's after-commit steps. Both run without a surrounding transaction
 * ({@code NOT_SUPPORTED}), so no connection or lock is held while a gateway answers; each opens its
 * own short transactions. Delivery is at least once, and both steps are safe to repeat: a verify
 * call never changes anything at the gateway, and billing's allocation is idempotent per payment.
 * A listener that throws (the gateway is down) is retried by the outbox's resubmission.
 * <p>
 * They do not use {@code ProcessedEvents.processOnce}: their database effects are idempotent by
 * state instead. A verify answer is applied under the intent's lock, and only moves an attempt that
 * is still {@code CREATED} or {@code PENDING}, so a repeat finds it settled and changes nothing; an
 * allocation runs only for an intent still {@code PAID}, under its lock, and billing records a
 * payment once per payment ID. Recording the event as processed would add nothing but a row.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 10): a verify
 * that the outbox abandons after its last resubmission (the gateway down for long) leaves a payment
 * the gateway captured {@code PENDING}, and nothing polls it yet: money at risk until reconciliation
 * (P1.D4) exists.
 */
@Component
class PaymentListeners {

	private final PaymentService payments;

	PaymentListeners(PaymentService payments) {
		this.payments = payments;
	}

	/**
	 * A webhook, a poll, the customer's return or the attempt's final verify timer asked for a
	 * server-side verify call.
	 */
	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(PaymentVerificationRequested event) {
		this.payments.verify(event.attemptId(), PaymentService.FINAL_VERIFY_CAUSE.equals(event.cause()));
	}

	/** A payment succeeded: allocate it to its invoices. */
	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(PaymentSucceeded event) {
		this.payments.allocate(event.intentId());
	}

}

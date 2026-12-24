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
 */
@Component
class PaymentListeners {

	private final PaymentService payments;

	PaymentListeners(PaymentService payments) {
		this.payments = payments;
	}

	/** A webhook or the customer's return asked for a server-side verify call. */
	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(PaymentVerificationRequested event) {
		this.payments.verify(event.attemptId());
	}

	/** A payment succeeded: allocate it to its invoices. */
	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(PaymentSucceeded event) {
		this.payments.allocate(event.intentId());
	}

}

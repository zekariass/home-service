package com.homeservice.api.billing;

import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A payment operation that is not possible, with the {@link #reason() reason}. The API answers 409.
 * A payment event that a transition table rejects throws
 * {@link com.homeservice.api.shared.statemachine.TransitionRejectedException} instead.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The payment operation is not possible.")
public class PaymentRefusedException extends RuntimeException {

	private final Reason reason;

	public PaymentRefusedException(Reason reason, String message) {
		super(message);
		this.reason = Objects.requireNonNull(reason, "reason");
	}

	public Reason reason() {
		return this.reason;
	}

	/** Why a payment operation is refused. */
	public enum Reason {

		/** An intent needs at least one invoice, each named once. */
		NO_INVOICES,

		/**
		 * An invoice of the intent does not accept payments, owes nothing, or (for an attempt) no longer
		 * owes what the intent pays.
		 */
		INVOICE_NOT_PAYABLE,

		/**
		 * An invoice already has an open intent: pay that one ({@code PaymentService#openIntentFor})
		 * (open question 9).
		 */
		INVOICE_HAS_OPEN_INTENT,

		/**
		 * A payment for an invoice was captured (its intent is {@code PAID}) and is not allocated yet:
		 * nothing else may be charged for the invoice until it is. Once allocated the invoice owes
		 * nothing; if billing refuses the allocation, the invoice can be paid again.
		 */
		PAYMENT_BEING_ALLOCATED,

		/** The invoices have different payers or currencies. */
		INVOICES_DIFFER,

		/**
		 * The intent is not open: it is paid or expired. Also for a retry of an attempt the gateway never
		 * acknowledged, once its intent is no longer open.
		 */
		INTENT_NOT_OPEN,

		/** The market offers no such payment method, or no gateway handles it. */
		METHOD_NOT_AVAILABLE,

		/** The idempotency key was used on this intent for a different request. */
		IDEMPOTENCY_KEY_REUSED,

		/** The intent has had as many attempts as allowed (open question 3). */
		TOO_MANY_ATTEMPTS,

		/** This actor may not do this (for example a customer paying someone else's invoice). */
		ACTOR_NOT_ALLOWED

	}

}

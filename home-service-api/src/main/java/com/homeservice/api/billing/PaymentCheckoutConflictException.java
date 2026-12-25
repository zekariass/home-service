package com.homeservice.api.billing;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A checkout or payment-link request that the state of the invoice, its payment or its
 * Idempotency-Key does not allow (409, contract {@code billing.yaml}, {@code PaymentConflict}). The
 * {@link Kind} is the problem type. The message names states and IDs only, never an amount, a phone
 * number or a token.
 */
public class PaymentCheckoutConflictException extends ErrorResponseException {

	/** The problem types of the 409 answers. */
	public enum Kind {

		/** Nothing owed, invoice closed, in a combined payment, a payment being confirmed, a link ended. */
		STATE_CONFLICT("payment-state-conflict", "Not allowed in the current state",
				"This invoice cannot be paid in its current state."),
		/** An attempt of the invoice is being processed: money may be moving. */
		PAYMENT_IN_PROGRESS("payment-in-progress", "Payment in progress",
				"A payment for this invoice is being processed. Wait for its result."),
		/** What is owed is no longer the amount the customer was shown. */
		AMOUNT_CHANGED("payment-amount-changed", "Amount changed", "The amount to pay has changed. Reload the checkout."),
		/** The intent, or the payment link, has had all its attempts. */
		ATTEMPTS_EXHAUSTED("payment-attempts-exhausted", "No attempts left",
				"This payment cannot be tried again. Contact support."),
		/** A request with the same Idempotency-Key is still being handled. */
		REQUEST_IN_PROGRESS("idempotency-request-in-progress", "Request in progress",
				"A request with this Idempotency-Key is still being handled. Retry shortly.");

		private final String type;

		private final String title;

		private final String detail;

		Kind(String type, String title, String detail) {
			this.type = "urn:home-service:problem:" + type;
			this.title = title;
			this.detail = detail;
		}

		public String type() {
			return this.type;
		}

	}

	private final Kind kind;

	private final String diagnostic;

	public PaymentCheckoutConflictException(Kind kind, String diagnostic) {
		super(HttpStatus.CONFLICT, problem(kind), null);
		this.kind = kind;
		this.diagnostic = diagnostic;
	}

	public Kind kind() {
		return this.kind;
	}

	@Override
	public String getMessage() {
		return "Payment conflict (" + this.kind + "): " + this.diagnostic;
	}

	private static ProblemDetail problem(Kind kind) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, kind.detail);
		problem.setType(URI.create(kind.type));
		problem.setTitle(kind.title);
		return problem;
	}

}

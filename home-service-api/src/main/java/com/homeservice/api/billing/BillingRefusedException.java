package com.homeservice.api.billing;

import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A billing operation that is not possible, with the {@link #reason() reason}. The API answers
 * 409. An invoice event that the transition table rejects throws
 * {@link com.homeservice.api.shared.statemachine.TransitionRejectedException} instead.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The billing operation is not possible.")
public class BillingRefusedException extends RuntimeException {

	private final Reason reason;

	public BillingRefusedException(Reason reason, String message) {
		super(message);
		this.reason = Objects.requireNonNull(reason, "reason");
	}

	public Reason reason() {
		return this.reason;
	}

	/** Why a billing operation is refused. */
	public enum Reason {

		/** The agreement is completed or cancelled. */
		AGREEMENT_ENDED,

		/** The agreement's currency is not its market's currency. */
		CURRENCY_NOT_MARKET_CURRENCY,

		/** An amount is in another currency than the invoice. */
		CURRENCY_MISMATCH,

		/** An invoice needs at least one line. */
		NO_LINES,

		/** The operation needs a draft, and the invoice is not one. */
		NOT_A_DRAFT,

		/** The invoice's status does not accept a payment. */
		PAYMENT_NOT_ACCEPTED,

		/** A share of a payment is more than the invoice still owes (overpayment, open question 7). */
		SHARE_EXCEEDS_BALANCE,

		/** One payment's invoices have different payers. */
		DIFFERENT_PAYERS,

		/** The payment is already allocated, differently. */
		PAYMENT_ALREADY_ALLOCATED,

		/** The invoice's status does not accept a credit note. */
		CREDIT_NOTE_NOT_ACCEPTED,

		/**
		 * The credit note is more than the invoice still owes (its total less credit notes and
		 * payments): credit against money already paid waits for the refund flow (open question 6).
		 */
		CREDIT_EXCEEDS_INVOICE,

		/** This actor may not do this (for example a customer issuing a credit note, staff recording a payment). */
		ACTOR_NOT_ALLOWED,

		/** The invoice charges nothing, so it is not issued (open question 12). */
		ZERO_TOTAL

	}

}

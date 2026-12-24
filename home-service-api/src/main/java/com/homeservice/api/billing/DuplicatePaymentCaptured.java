package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * The gateway confirmed a successful attempt for something already settled: the customer paid
 * twice. Either another attempt had already paid the intent, or the intent's invoices were paid
 * another way since it was raised (through another intent, for example after this one expired, or
 * by finance). The attempt is {@link PaymentAttemptStatus#DUPLICATE}; it is not allocated or posted
 * as a payment. The money must go back to the customer.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 4): how a duplicate is refunded (automatically
 * through the gateway where it supports refunds, or through finance's manual refund workflow with
 * maker-checker, Design §10.7) and how it is posted to the ledger are not decided. Finance and
 * reconciliation (P1.D4) listen here.
 *
 * @param cause what had already settled it
 */
public record DuplicatePaymentCaptured(UUID eventId, UUID marketId, UUID intentId, UUID attemptId, String gateway,
		Cause cause) implements MarketEvent {

	/** What had already settled what the attempt paid. */
	public enum Cause {

		/** Another attempt of the intent had succeeded. */
		INTENT_ALREADY_PAID,

		/** The intent's invoices were paid another way since it was raised. */
		INVOICES_ALREADY_SETTLED

	}

}

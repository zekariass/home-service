package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * The gateway confirmed a second successful attempt on an intent that another attempt had already
 * paid: the customer paid twice. The attempt is {@link PaymentAttemptStatus#DUPLICATE}; it is not
 * allocated or posted as a payment. The money must go back to the customer.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 4): how a duplicate is refunded (automatically
 * through the gateway where it supports refunds, or through finance's manual refund workflow with
 * maker-checker, Design §10.7) and how it is posted to the ledger are not decided. Finance and
 * reconciliation (P1.D4) listen here.
 */
public record DuplicatePaymentCaptured(UUID eventId, UUID marketId, UUID intentId, UUID attemptId, String gateway)
		implements MarketEvent {

}

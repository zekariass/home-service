package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Billing refused to allocate a captured payment ({@link PaymentIntentStatus#ALLOCATION_REFUSED}),
 * for example because its invoices were settled another way while the payment was being confirmed.
 * The money was received but pays nothing: finance must allocate it elsewhere or refund it.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 7): what finance does with it is not
 * decided. Finance and reconciliation (P1.D4) listen here.
 *
 * @param paymentId the payment (the intent's successful attempt)
 * @param reason billing's reason ({@link BillingRefusedException.Reason})
 */
public record PaymentAllocationRefused(UUID eventId, UUID marketId, UUID intentId, UUID paymentId, String reason)
		implements MarketEvent {

}

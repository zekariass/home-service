package com.homeservice.api.billing;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A gateway reported an attempt succeeded for another amount or currency than its intent's (Design
 * §10.10: an amount mismatch, for the reconciliation exception queue, P1.D4). The attempt stays
 * unconfirmed and pays nothing; the gateway's report is stored on the attempt. Raised once per
 * distinct report.
 */
public record PaymentAmountMismatch(UUID eventId, UUID marketId, UUID intentId, UUID attemptId, String gateway)
		implements MarketEvent {

}

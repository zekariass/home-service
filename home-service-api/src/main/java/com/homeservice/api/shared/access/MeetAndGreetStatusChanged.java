package com.homeservice.api.shared.access;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A meet-and-greet's status changed (support.yaml, EVENTS; Plan P1.S1): published by the support
 * module in the transaction of the change, IDs and codes only, never names, notes or child or
 * elder details. Assignment reacts to a REVOKED one ({@code SafeguardingListeners}). It lives here,
 * beside the access log, because assignment cannot use the support module (support implements
 * assignment's {@code SafeguardingClearanceSource}, so the other direction would be a cycle).
 * @param from the previous status, or null for the creation
 * @param to the new status, a support {@code MeetAndGreetStatus} name
 * @param customerId the household (support.yaml Q5)
 */
public record MeetAndGreetStatusChanged(UUID eventId, UUID marketId, UUID meetAndGreetId, UUID providerId,
		UUID customerId, String categoryCode, @Nullable String from, String to) implements MarketEvent {

	/** The status a revocation leaves. */
	public static final String REVOKED = "REVOKED";

}

package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A grant with credit left expires soon ({@code creditExpiryReminderDays} before), for a reminder
 * through communications, whose category is its own decision. IDs and the time only.
 */
public record ServiceCreditExpiring(UUID eventId, UUID marketId, UUID grantId, UUID customerId, Instant expiresAt)
		implements MarketEvent {

}

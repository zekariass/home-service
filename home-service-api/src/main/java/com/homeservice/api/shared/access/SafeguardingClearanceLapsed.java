package com.homeservice.api.shared.access;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider's safeguarding clearance lapsed by time (support.yaml, RE-VERIFICATION LAPSES; owner
 * decision 2027-01-01: treated like a revocation): a police clearance or health check expired, or
 * its re-verification fell due. Published by the support module's lapse timer, IDs only, never which
 * check or why. Assignment ends the provider's work on enhanced-tier visits starting at or after
 * {@code lapsedAt} for which the provider is no longer cleared ({@code SafeguardingListeners}). It
 * lives here, beside {@link MeetAndGreetStatusChanged}, because assignment cannot use the support
 * module.
 * @param lapsedAt the start of the lapse day in the market's time zone
 */
public record SafeguardingClearanceLapsed(UUID eventId, UUID marketId, UUID providerId, Instant lapsedAt)
		implements MarketEvent {
}

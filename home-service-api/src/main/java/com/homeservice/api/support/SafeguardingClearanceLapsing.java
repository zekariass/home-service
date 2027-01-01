package com.homeservice.api.support;

import java.time.LocalDate;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider's safeguarding check lapses by time soon (owner decision 2027-01-01: a reminder
 * {@code clearanceLapseReminderDays} before, ILLUSTRATIVE): published by the reminder timer, IDs and
 * the day only, never which check. The support module sends the provider's notice from it; a staff
 * notice is a follow-up (no staff recipient in the communications module yet).
 * @param lapsesOn the market-local day the check stops clearing the provider
 */
public record SafeguardingClearanceLapsing(UUID eventId, UUID marketId, UUID providerId, LocalDate lapsesOn)
		implements MarketEvent {
}

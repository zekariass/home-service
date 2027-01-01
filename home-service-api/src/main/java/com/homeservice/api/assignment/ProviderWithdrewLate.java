package com.homeservice.api.assignment;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A provider withdrew from an accepted job within {@code lateWithdrawalHoursBefore} of its start, in
 * the app or through operations (assignment.yaml PROVIDER WITHDRAWAL, EVENTS; register C0-C Q13):
 * the event of the provider's reliability record, whose count {@link ProviderReliability} gives.
 */
public record ProviderWithdrewLate(UUID eventId, UUID marketId, UUID providerId, UUID assignmentId,
		UUID occurrenceId) implements MarketEvent {
}

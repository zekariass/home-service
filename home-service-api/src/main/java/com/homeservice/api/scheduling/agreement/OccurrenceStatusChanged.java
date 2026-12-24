package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An occurrence was skipped, rescheduled or cancelled. Provider assignment releases the provider,
 * and billing works out any credit, from the occurrence and the change request.
 *
 * @param changeRequestId the change request that caused it, if any (a plan change, a pause, a
 * skip or a reschedule)
 */
public record OccurrenceStatusChanged(UUID eventId, UUID marketId, UUID agreementId, UUID occurrenceId,
		OccurrenceStatus from, OccurrenceStatus to, @Nullable UUID changeRequestId) implements MarketEvent {

}

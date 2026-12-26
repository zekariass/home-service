package com.homeservice.api.assignment;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * The set of ACCEPTED assignments of an occurrence changed, or a slot was added, removed or changed
 * (assignment.yaml EVENTS): fulfilment changes its visit lockVersion from it, and communications tells
 * the customer about a replacement.
 * @param leadAssignmentId the ACCEPTED LEAD assignment, if any
 */
public record OccurrenceTeamChanged(UUID eventId, UUID marketId, UUID occurrenceId,
		@Nullable UUID leadAssignmentId) implements MarketEvent {
}

package com.homeservice.api.assignment;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An assignment changed status, or was created ({@code from} null): published after commit on every
 * transition (assignment.yaml EVENTS). Communications sends the offer and job notices from it
 * ({@code smsRequested} for an offer staff asked to announce by SMS too). IDs and codes only.
 */
public record AssignmentStatusChanged(UUID eventId, UUID marketId, UUID assignmentId, UUID occurrenceId,
		UUID slotId, UUID providerId, AssignmentRole role, @Nullable AssignmentStatus from, AssignmentStatus to,
		boolean smsRequested) implements MarketEvent {
}

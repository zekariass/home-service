package com.homeservice.api.assignment;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An occurrence's staffing record was escalated (assignment.yaml ESCALATION AND THE QUEUE, PROVIDER
 * WITHDRAWAL, EVENTS): for the operations notification (communications). Published for each late
 * withdrawal.
 */
public record OccurrenceStaffingEscalated(UUID eventId, UUID marketId, UUID occurrenceId) implements MarketEvent {
}

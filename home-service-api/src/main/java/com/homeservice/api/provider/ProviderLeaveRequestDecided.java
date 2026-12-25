package com.homeservice.api.provider;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * Staff approved or declined a leave request; the provider is to be notified (provider.yaml
 * `approveLeaveRequest`, `declineLeaveRequest`), with the message written for them, which the
 * communications module reads through this module (Follow-ups). IDs and the new status only.
 */
public record ProviderLeaveRequestDecided(UUID eventId, UUID marketId, UUID providerId, UUID leaveRequestId,
		LeaveRequestStatus status) implements MarketEvent {
}

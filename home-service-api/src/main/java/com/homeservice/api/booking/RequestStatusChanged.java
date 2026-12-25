package com.homeservice.api.booking;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A request's status changed (every row of the request's transition table), published in the
 * transaction that changed it. IDs and statuses only, never personal data. The communications
 * module will notify the customer from it (clarification asked, request declined; Follow-ups).
 */
public record RequestStatusChanged(UUID eventId, UUID marketId, UUID requestId, UUID customerId,
		RequestStatus previousStatus, RequestStatus newStatus) implements MarketEvent {

}

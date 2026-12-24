package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A change request was recorded ({@code from} is {@code null}), decided, expired or applied.
 * Billing invoices an applied request's charge, and assignment finds a provider for an applied
 * replacement, from {@link ChangeRequestService#get}.
 */
public record ChangeRequestStatusChanged(UUID eventId, UUID marketId, UUID changeRequestId, UUID agreementId,
		@Nullable UUID occurrenceId, ChangeRequestKind kind, @Nullable ChangeRequestStatus from,
		ChangeRequestStatus to) implements MarketEvent {

}

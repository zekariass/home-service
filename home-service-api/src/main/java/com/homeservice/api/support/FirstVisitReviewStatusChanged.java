package com.homeservice.api.support;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A first-visit review's status changed, or it was created ({@code from} null): published in the
 * transaction of the change, delivered after commit (support.yaml, EVENTS), for the communications
 * module (notify the safeguarding officer, a follow-up). IDs and codes only.
 * @param from the previous FirstVisitReviewStatus name, or null for the creation
 * @param to the new FirstVisitReviewStatus name
 */
public record FirstVisitReviewStatusChanged(UUID eventId, UUID marketId, UUID reviewId, UUID occurrenceId,
		UUID providerId, @Nullable String from, String to) implements MarketEvent {
}

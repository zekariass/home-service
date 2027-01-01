package com.homeservice.api.shared.access;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A first-visit review is past its block time and still PENDING (support.yaml FIRST-VISIT REVIEWS,
 * Q7: "block the next visit when a review is more than 48 hours overdue"). Decided 2027-01-01
 * (orchestrator, following the owner's lapse decision): the overdue block releases the provider's
 * not-yet-begun visits with the household in the category; the assignment module does it. Here, not
 * in support, because assignment cannot depend on support (support implements assignment's SPI).
 * IDs and codes only.
 */
public record FirstVisitReviewOverdue(UUID eventId, UUID marketId, UUID reviewId, UUID providerId, UUID customerId,
		String categoryCode) implements MarketEvent {
}

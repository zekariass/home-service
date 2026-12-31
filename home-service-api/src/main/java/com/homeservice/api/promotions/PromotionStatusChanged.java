package com.homeservice.api.promotions;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A promotion moved through its transition table. IDs and statuses only, never the code. */
public record PromotionStatusChanged(UUID eventId, UUID marketId, UUID promotionId, PromotionStatus from,
		PromotionStatus to) implements MarketEvent {

}

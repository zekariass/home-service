package com.homeservice.api.shared.events;

import java.util.UUID;

import com.homeservice.api.shared.id.UuidV7;

/** A market event used only by the outbox tests. */
public record OutboxTestEvent(UUID eventId, UUID marketId) implements MarketEvent {

	/** An event in a market of its own. */
	public static OutboxTestEvent create() {
		return inMarket(UuidV7.next());
	}

	public static OutboxTestEvent inMarket(UUID marketId) {
		return new OutboxTestEvent(UuidV7.next(), marketId);
	}

}

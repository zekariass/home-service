package com.homeservice.api.shared.events;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.id.UuidV7;

/** A domain event used only by the outbox tests. */
public record OutboxTestEvent(UUID eventId, @Nullable UUID marketId) implements DomainEvent {

	public static OutboxTestEvent create() {
		return new OutboxTestEvent(UuidV7.next(), null);
	}

	public static OutboxTestEvent inMarket(UUID marketId) {
		return new OutboxTestEvent(UuidV7.next(), marketId);
	}

}

package com.homeservice.api.shared.events;

import java.util.UUID;

/** A domain event used only by the outbox tests. */
public record OutboxTestEvent(UUID eventId) implements DomainEvent {

	public static OutboxTestEvent create() {
		return new OutboxTestEvent(UUID.randomUUID());
	}

}

package com.homeservice.api.shared.events;

import java.util.UUID;

import com.homeservice.api.shared.id.UuidV7;

/** A platform event used only by the outbox tests. */
public record OutboxPlatformTestEvent(UUID eventId) implements PlatformEvent {

	public static OutboxPlatformTestEvent create() {
		return new OutboxPlatformTestEvent(UuidV7.next());
	}

}

package com.homeservice.api.shared.events;

import java.util.UUID;

/**
 * A domain event published by a module. Every event carries its own ID, set once when the event
 * is created, so consumers can recognise a redelivery (Design §15.8).
 * <p>
 * An event is either a {@link MarketEvent}, which happened in one market and whose asynchronous
 * listeners run in that market, or a {@link PlatformEvent}, which belongs to no market and whose
 * listeners run without one (AGENTS.md section 6). The interface is sealed, so every event says
 * which; there is no "no market" by omission.
 */
public sealed interface DomainEvent permits MarketEvent, PlatformEvent {

	/** This event's unique ID (a UUIDv7). The same event delivered twice has the same ID. */
	UUID eventId();

}

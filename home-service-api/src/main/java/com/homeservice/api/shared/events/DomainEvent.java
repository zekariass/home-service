package com.homeservice.api.shared.events;

import java.util.UUID;

/**
 * A domain event published by a module. Every event carries its own ID, set once when the event
 * is created, so consumers can recognise a redelivery (Design §15.8).
 */
public interface DomainEvent {

	/** This event's unique ID. The same event delivered twice has the same ID. */
	UUID eventId();

}

package com.homeservice.api.shared.events;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A domain event published by a module. Every event carries its own ID, set once when the event
 * is created, so consumers can recognise a redelivery (Design §15.8), and the market it happened
 * in, so asynchronous listeners run in that market (AGENTS.md section 6).
 */
public interface DomainEvent {

	/** This event's unique ID (a UUIDv7). The same event delivered twice has the same ID. */
	UUID eventId();

	/**
	 * The market the event belongs to, usually {@code MarketScope.require()} when it is created.
	 * An {@code @ApplicationModuleListener} receiving the event runs in this market's scope,
	 * entered before its transaction starts. {@code null} only for platform-wide events, whose
	 * listeners run without a market.
	 */
	@Nullable UUID marketId();

}

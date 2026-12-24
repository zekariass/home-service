package com.homeservice.api.shared.events;

import java.util.UUID;

/**
 * A domain event that happened in one market: almost every business event. An
 * {@code @ApplicationModuleListener} receiving it runs in that market's scope, entered before the
 * listener's transaction starts.
 */
public non-sealed interface MarketEvent extends DomainEvent {

	/**
	 * The market the event happened in, usually {@code MarketScope.require()} when the event is
	 * created. Never {@code null}.
	 */
	UUID marketId();

}

package com.homeservice.api.shared.events;

/**
 * A domain event that belongs to no market, for platform-wide matters (reference data changed, a
 * market was added). Its {@code @ApplicationModuleListener}s run without a market scope, so they
 * see no market-scoped data; one that has work in each market enters each market's scope itself,
 * with a transaction inside each. Implement {@link MarketEvent} instead whenever the event
 * happened in a market.
 */
public non-sealed interface PlatformEvent extends DomainEvent {

}

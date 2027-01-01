package com.homeservice.api.markets;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A DRAFT market was created in Admin (markets.yaml createAdminMarket). No personal data. */
public record MarketCreated(UUID eventId, UUID marketId, String code) implements MarketEvent {

}

package com.homeservice.api.markets;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A market went LIVE, as the owner approved its go-live request (markets.yaml MARKET STATUS). P1.Y4
 * publishes the market's directory entry from it.
 */
public record MarketWentLive(UUID eventId, UUID marketId, String code) implements MarketEvent {

}

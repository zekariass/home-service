package com.homeservice.api.markets;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** A go-live request was made, withdrawn, approved or rejected (markets.yaml GO-LIVE). */
public record GoLiveRequestStatusChanged(UUID eventId, UUID marketId, UUID requestId, GoLiveRequestView.Status status)
		implements MarketEvent {

}

package com.homeservice.api.markets;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A coverage zone was drawn, redrawn, renamed, activated or deactivated in Admin (markets.yaml,
 * EVENTS; createAdminCoverageZone, updateAdminCoverageZone): coverage checks from then on use its
 * current boundary and flags. IDs only, no personal data.
 */
public record CoverageZoneChanged(UUID eventId, UUID marketId, UUID zoneId, UUID cityId) implements MarketEvent {

}

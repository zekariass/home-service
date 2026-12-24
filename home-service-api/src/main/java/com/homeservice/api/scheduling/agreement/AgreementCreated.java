package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * An agreement was created from an accepted offer. Published once per agreement, in the
 * transaction that created it.
 */
public record AgreementCreated(UUID eventId, UUID marketId, UUID agreementId, UUID offerId, AgreementKind kind)
		implements MarketEvent {

}

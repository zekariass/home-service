package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/** An agreement moved through its transition table. */
public record AgreementStatusChanged(UUID eventId, UUID marketId, UUID agreementId, AgreementStatus from,
		AgreementStatus to, AgreementEvent event) implements MarketEvent {

}

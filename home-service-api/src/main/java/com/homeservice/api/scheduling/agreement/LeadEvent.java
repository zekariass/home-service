package com.homeservice.api.scheduling.agreement;

/**
 * The lead events of the occurrence transition table, which only the assignment module applies
 * (assignment.yaml STATUS DOMAINS), through {@link OccurrenceLeads#apply}.
 */
public enum LeadEvent {

	/** SCHEDULED to PROVIDER_CONFIRMED [provider, staff, system]: a lead accepted. */
	CONFIRM_PROVIDER(OccurrenceEvent.CONFIRM_PROVIDER),

	/**
	 * PROVIDER_CONFIRMED or EN_ROUTE back to SCHEDULED [staff, provider, system]: the lead was
	 * released or withdrew, and nobody took their place.
	 */
	RELEASE_LEAD(OccurrenceEvent.RELEASE_LEAD),

	/**
	 * PROVIDER_CONFIRMED or EN_ROUTE to PROVIDER_CONFIRMED [provider, staff, system]: another
	 * provider accepted the lead slot in the lead's place.
	 */
	REPLACE_LEAD(OccurrenceEvent.REPLACE_LEAD);

	private final OccurrenceEvent event;

	LeadEvent(OccurrenceEvent event) {
		this.event = event;
	}

	OccurrenceEvent event() {
		return this.event;
	}

}

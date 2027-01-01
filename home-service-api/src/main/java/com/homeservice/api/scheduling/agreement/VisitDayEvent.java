package com.homeservice.api.scheduling.agreement;

/**
 * The visit-day events of the occurrence transition table, which only the fulfilment module applies
 * (fulfilment.yaml, VISIT-DAY TRANSITIONS), through {@link OccurrenceVisitDay#apply}.
 */
public enum VisitDayEvent {

	/** PROVIDER_CONFIRMED to EN_ROUTE [provider, staff]; guard: {@link VisitDayFacts#windowOpen()}. */
	DEPART(OccurrenceEvent.DEPART),

	/** EN_ROUTE back to PROVIDER_CONFIRMED [staff]. */
	UNDO_DEPART(OccurrenceEvent.UNDO_DEPART),

	/**
	 * PROVIDER_CONFIRMED or EN_ROUTE to ARRIVED [provider, staff]; guard: the check-in window is open
	 * and the evidence was accepted ({@link VisitDayFacts#windowOpen()} and
	 * {@link VisitDayFacts#evidenceAccepted()}).
	 */
	CHECK_IN(OccurrenceEvent.CHECK_IN),

	/** ARRIVED to IN_PROGRESS [provider, staff]. */
	START(OccurrenceEvent.START),

	/** IN_PROGRESS to COMPLETED [provider, staff]; guard: {@link VisitDayFacts#evidenceAccepted()}. */
	COMPLETE(OccurrenceEvent.COMPLETE),

	/**
	 * PROVIDER_CONFIRMED or EN_ROUTE to MISSED [staff]; guard: the mark-missed window has opened
	 * ({@link VisitDayFacts#windowOpen()}).
	 */
	MARK_MISSED(OccurrenceEvent.MARK_MISSED),

	/** ARRIVED or IN_PROGRESS to MISSED [staff]: a GPS check-in rejected by operations. */
	REJECT_CHECK_IN(OccurrenceEvent.REJECT_CHECK_IN),

	/**
	 * PROVIDER_CONFIRMED or EN_ROUTE to NO_ACCESS [staff]: confirming the lead's PENDING no-access
	 * report; guard: the report is pending ({@link VisitDayFacts#noAccessReportPending()}).
	 */
	CONFIRM_NO_ACCESS(OccurrenceEvent.CONFIRM_NO_ACCESS);

	private final OccurrenceEvent event;

	VisitDayEvent(OccurrenceEvent event) {
		this.event = event;
	}

	OccurrenceEvent event() {
		return this.event;
	}

}

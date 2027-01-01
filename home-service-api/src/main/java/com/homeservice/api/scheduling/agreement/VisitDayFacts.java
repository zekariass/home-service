package com.homeservice.api.scheduling.agreement;

/**
 * What the fulfilment module checked before it asks for a visit-day transition, which the occurrence
 * table's guards test again (fulfilment.yaml, MODULE OWNERSHIP: scheduling must not depend on
 * fulfilment, so its guards can re-test only the state, the actor and these facts). Fulfilment is
 * responsible for them; see {@link VisitDayEvent} for which event reads which fact.
 *
 * @param windowOpen the event's window is open now (server time): the en-route window for
 * {@link VisitDayEvent#DEPART}, the check-in window for {@link VisitDayEvent#CHECK_IN}, the
 * mark-missed window for {@link VisitDayEvent#MARK_MISSED}
 * @param evidenceAccepted the event's evidence was accepted: a check-in code, QR value, GPS fix or
 * staff confirmation for {@link VisitDayEvent#CHECK_IN}, the completion photos for
 * {@link VisitDayEvent#COMPLETE}
 * @param noAccessReportPending the lead's no-access report is PENDING, which staff confirm with
 * {@link VisitDayEvent#CONFIRM_NO_ACCESS}
 */
public record VisitDayFacts(boolean windowOpen, boolean evidenceAccepted, boolean noAccessReportPending) {

	/** No fact holds: for the events that read none. */
	public static final VisitDayFacts NONE = new VisitDayFacts(false, false, false);

	/** The facts of the events that read the window or the evidence, without a pending report. */
	public VisitDayFacts(boolean windowOpen, boolean evidenceAccepted) {
		this(windowOpen, evidenceAccepted, false);
	}

}

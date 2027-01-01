package com.homeservice.api.scheduling.agreement;

/**
 * The events of the occurrence transition table: this module's own rows (skip, reschedule,
 * cancel) and the visit-day rows fulfilment drives through {@link OccurrenceVisitDay}
 * ({@link VisitDayEvent}).
 */
enum OccurrenceEvent {

	/** An applied skip or pause. */
	SKIP,

	/** An applied reschedule: replaced by a new, linked occurrence. */
	RESCHEDULE,

	/** A plan change removed it, or its agreement was cancelled. */
	CANCEL,

	/** Visit day: the lead set off (fulfilment). */
	DEPART,

	/** Visit day: a departure undone by staff (fulfilment). */
	UNDO_DEPART,

	/** Visit day: the lead checked in (fulfilment). */
	CHECK_IN,

	/** Visit day: the work started (fulfilment). */
	START,

	/** Visit day: the work was completed (fulfilment). */
	COMPLETE,

	/** Visit day: staff marked a provider no-show (fulfilment). */
	MARK_MISSED,

	/** Visit day: staff rejected a GPS check-in of a visit under way (fulfilment). */
	REJECT_CHECK_IN,

	/** Visit day: staff confirmed the lead's no-access report (fulfilment, P1.E1b). */
	CONFIRM_NO_ACCESS

}

package com.homeservice.api.scheduling.agreement;

/** The events of this module's rows of the occurrence transition table. */
enum OccurrenceEvent {

	/** An applied skip or pause. */
	SKIP,

	/** An applied reschedule: replaced by a new, linked occurrence. */
	RESCHEDULE,

	/** A plan change removed it, or its agreement was cancelled. */
	CANCEL

}

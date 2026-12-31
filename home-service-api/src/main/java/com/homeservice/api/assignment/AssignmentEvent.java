package com.homeservice.api.assignment;

/** What happens to an assignment: the events of {@link AssignmentLifecycle#TABLE}. */
public enum AssignmentEvent {

	/** Staff send the offer of a candidate outside the quiet hours: the window runs at once. */
	OFFER,

	/** Staff send the offer of a candidate inside the quiet hours: the window opens when they end. */
	OFFER_DEFERRED,

	/** Staff record a candidate's acceptance, given by phone, SMS or in person. */
	RECORD_ACCEPTANCE,

	/** Staff record a candidate's decline. */
	RECORD_DECLINE,

	/** The candidate hold ended before the candidate was offered or answered. */
	LAPSE,

	/** The quiet hours ended: the window of an OFFERED assignment opens. */
	OPEN_WINDOW,

	/** The provider accepts the offer, in the app or as staff record it. */
	ACCEPT,

	/** The provider declines the offer, in the app or as staff record it. */
	DECLINE,

	/** The response window passed, or staff record that the provider did not answer. */
	EXPIRE,

	/** Staff or the system withdraw a candidate or an open offer. */
	CANCEL,

	/** The occurrence ended or was retimed (OCCURRENCE CHANGES). */
	OCCURRENCE_CHANGED,

	/** Staff or the system release an accepted provider. */
	RELEASE,
	/** The provider withdraws from an accepted job in the app, before it begins (PROVIDER WITHDRAWAL). */
	WITHDRAW,

	/** The replacement of an accepted provider was accepted. */
	REPLACED

}

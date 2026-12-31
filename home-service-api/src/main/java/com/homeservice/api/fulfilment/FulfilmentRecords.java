package com.homeservice.api.fulfilment;

/** The record types fulfilment writes to the StatusHistory and the AuditLog. */
final class FulfilmentRecords {

	static final String VISIT = "fulfilment.visit";

	static final String CHECK_IN = "fulfilment.check-in";

	static final String ALERT = "fulfilment.visit-alert";

	static final String GPS_FIX = "fulfilment.gps-fix";

	static final String NO_ACCESS_REPORT = "fulfilment.no-access-report";

	static final String RATING = "fulfilment.rating";

	/** A provider's rating summary, the target of its publication timers (not a status domain). */
	static final String RATING_SUMMARY = "fulfilment.provider-rating-summary";

	private FulfilmentRecords() {
	}

}

package com.homeservice.api.fulfilment;

/** The record types fulfilment writes to the StatusHistory and the AuditLog. */
final class FulfilmentRecords {

	static final String VISIT = "fulfilment.visit";

	static final String CHECK_IN = "fulfilment.check-in";

	static final String ALERT = "fulfilment.visit-alert";

	static final String GPS_FIX = "fulfilment.gps-fix";

	private FulfilmentRecords() {
	}

}

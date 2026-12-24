package com.homeservice.api.scheduling.agreement;

import com.homeservice.api.shared.reference.ReferenceCodeFormat;

/**
 * The three commercial models (Design §4), which share one agreement model underneath (§4.3).
 */
public enum AgreementKind {

	/** A single engagement: exactly one occurrence. */
	ONE_TIME_ORDER("OR"),

	/** A service cycle that generates visits from a weekly schedule (Design §4.1). */
	RECURRING_PLAN("PL"),

	/** A dedicated provider on regular hours: shifts from a weekly schedule (Design §4.2). */
	PLACEMENT("PM");

	private final ReferenceCodeFormat referenceFormat;

	AgreementKind(String referencePrefix) {
		this.referenceFormat = ReferenceCodeFormat.withPrefix(referencePrefix);
	}

	/** The format of the customer-facing reference: {@code OR-}, {@code PL-} or {@code PM-}. */
	public ReferenceCodeFormat referenceFormat() {
		return this.referenceFormat;
	}

}

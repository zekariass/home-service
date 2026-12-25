package com.homeservice.api.booking;

/**
 * Where a request is in its own lifecycle (Design §8.5). Provider-search progress is on the
 * assignment records, not here. {@link #SHORTLISTING} and {@link #MEET_AND_GREET} are the
 * placement steps (Design §4.2); placements are not in Phase 1a, so no transition reaches them yet.
 */
public enum RequestStatus {

	DRAFT, SUBMITTED, UNDER_REVIEW, CLARIFICATION_REQUIRED, SHORTLISTING, MEET_AND_GREET, OFFERED, ACCEPTED, WITHDRAWN,
	DECLINED, EXPIRED;

	/** Whether the customer may still change the request's details (contract `updateMyRequest`). */
	public boolean customerMayChange() {
		return this == DRAFT || this == CLARIFICATION_REQUIRED;
	}

}

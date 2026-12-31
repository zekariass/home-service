package com.homeservice.api.assignment;

/**
 * Where an assignment is in its own lifecycle (assignment.yaml AssignmentStatus, STATUS DOMAINS;
 * Design §8.5 "provider assignment"). DECLINED, EXPIRED, CANCELLED and RELEASED are final.
 */
public enum AssignmentStatus {

	CANDIDATE_IDENTIFIED, OFFERED, AWAITING_RESPONSE, ACCEPTED, DECLINED, EXPIRED, CANCELLED, RELEASED;

	/** CANDIDATE_IDENTIFIED, OFFERED or AWAITING_RESPONSE: holding the provider's time, not yet answered. */
	public boolean pending() {
		return this == CANDIDATE_IDENTIFIED || this == OFFERED || this == AWAITING_RESPONSE;
	}

	/** OFFERED or AWAITING_RESPONSE: the provider can answer it. */
	public boolean open() {
		return this == OFFERED || this == AWAITING_RESPONSE;
	}

	/** Pending or ACCEPTED: the assignment holds its slot and its provider is on the occurrence. */
	public boolean holdsSlot() {
		return pending() || this == ACCEPTED;
	}

}

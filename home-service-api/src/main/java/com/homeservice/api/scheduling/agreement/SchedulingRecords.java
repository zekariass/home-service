package com.homeservice.api.scheduling.agreement;

/**
 * The record types this module writes to the status history ({@code StatusHistory}) and uses
 * as timer targets, for reading a timeline, for example
 * {@code statusHistory.timeline(marketId, SchedulingRecords.OCCURRENCE, occurrenceId)}.
 */
public final class SchedulingRecords {

	/** An agreement. */
	public static final String AGREEMENT = "scheduling.agreement";

	/** An occurrence. */
	public static final String OCCURRENCE = "scheduling.occurrence";

	/** A change request. */
	public static final String CHANGE_REQUEST = "scheduling.change-request";

	private SchedulingRecords() {
	}

}

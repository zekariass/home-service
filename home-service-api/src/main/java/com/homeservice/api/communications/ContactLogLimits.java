package com.homeservice.api.communications;

import java.time.Duration;

/** The contact log's API limits (communications.yaml CONFIGURATION): not business rules. */
public final class ContactLogLimits {

	/** {@code timelineMaxRelatedRecords}: the most related records a timeline reads. */
	public static final int TIMELINE_MAX_RELATED_RECORDS = 200;

	/** {@code followUpMaxDaysAhead}: how far ahead a follow-up may be due, as elapsed time. */
	public static final Duration FOLLOW_UP_MAX_AHEAD = Duration.ofDays(366);

	private ContactLogLimits() {
	}

}

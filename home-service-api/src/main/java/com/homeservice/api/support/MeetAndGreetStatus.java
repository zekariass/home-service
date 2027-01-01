package com.homeservice.api.support;

/** Where a meet-and-greet is in its lifecycle (support.yaml MeetAndGreetStatus). NOT_SUITABLE, REJECTED, CANCELLED, REVOKED and EXPIRED are final; EXPIRED is reached only with a MEET_AND_GREET re-verification interval, which no market sets (Q3). */
public enum MeetAndGreetStatus {

	SCHEDULED, AWAITING_APPROVAL, APPROVED, NOT_SUITABLE, REJECTED, CANCELLED, REVOKED, EXPIRED

}

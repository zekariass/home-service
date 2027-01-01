package com.homeservice.api.support;

/** Why a meet-and-greet was not held. SYSTEM_CONTEXT_ENDED is the system's only. */
public enum MeetAndGreetCancellationReason {

	PROVIDER_UNAVAILABLE, HOUSEHOLD_UNAVAILABLE, NO_SHOW_PROVIDER, NO_SHOW_HOUSEHOLD, NO_LONGER_NEEDED, SYSTEM_CONTEXT_ENDED, OTHER

}

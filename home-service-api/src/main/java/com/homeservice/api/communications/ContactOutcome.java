package com.homeservice.api.communications;

/**
 * Design §8.4's contact outcomes and §8.5's RESOLVED (communications.yaml ContactOutcome). None of
 * them changes a status: PROVIDER_ACCEPTED records what the provider said, nothing more.
 */
public enum ContactOutcome {

	REACHED, NO_ANSWER, BUSY, CALL_BACK_REQUESTED, PROVIDER_ACCEPTED, PROVIDER_DECLINED, CLARIFICATION_NEEDED,
	ESCALATED, RESOLVED

}

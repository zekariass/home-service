package com.homeservice.api.assignment;

/**
 * A mandatory requirement a provider fails: never overridable (Design §8.1: "an override can never
 * bypass safety, qualification or legal requirements"; assignment.yaml BLOCKERS, Q5, Q16).
 * HOUSEHOLD_BLOCK covers both a customer's "do not send again" and an upheld unsafe-household flag,
 * and never says which. MEET_AND_GREET_NOT_RECORDED and SAFEGUARDING_REQUIREMENT_NOT_MET are the
 * safeguarding clearance's ({@link SafeguardingGate}, support.yaml CLEARANCE).
 */
public enum CandidateBlockerCode {

	PROVIDER_NOT_ELIGIBLE, TIME_CONFLICT, ON_LEAVE, WORK_LIMIT, HOUSEHOLD_BLOCK, MEET_AND_GREET_NOT_RECORDED,
	ALREADY_ON_OCCURRENCE, SAFEGUARDING_REQUIREMENT_NOT_MET

}

package com.homeservice.api.assignment;

/**
 * A soft constraint: choosing the provider is an override with a reason (assignment.yaml FLAGS, Q5).
 */
public enum CandidateFlagCode {

	OUTSIDE_COVERAGE, BEYOND_RADIUS, OUTSIDE_AVAILABILITY, LANGUAGE_MISMATCH, RESPONDED_BEFORE

}

package com.homeservice.api.assignment;

/**
 * The order of candidates (assignment.yaml CandidateSort). SCORE: by score, then by rounded
 * distance, then by workload and provider ID. DISTANCE: by rounded distance, then by score, then by
 * workload and provider ID. Distances are from each provider's search point, never the home.
 */
public enum CandidateSort {

	SCORE, DISTANCE

}

package com.homeservice.api.assignment;

/**
 * Whether a job's details are shown now (contract schema {@code MyJobDetailsStatus}; assignment.yaml
 * CUSTOMER DATA IN OFFERS AND JOBS): NOT_YET_RELEASED before {@code detailsAvailableFrom}, RELEASED
 * with the details, ENDED once the visit ended or {@code offlineRetainUntil} passed, WITHHELD while
 * the provider cannot receive them.
 */
public enum MyJobDetailsStatus {
	NOT_YET_RELEASED, RELEASED, ENDED, WITHHELD
}

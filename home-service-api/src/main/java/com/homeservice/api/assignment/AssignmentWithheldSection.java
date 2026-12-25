package com.homeservice.api.assignment;

/**
 * A section left out of a response because the caller lacks its permission (assignment.yaml
 * AssignmentWithheldSection). VETTING_DETAILS ({@code provider.view-vetting-details}): the stage of an
 * eligibility reason that is a vetting check, and an {@code eligibleUntil} that rests on one (provider
 * Q25). SERVICE_LOCATION ({@code booking.view-requests}): the map pin. PAY
 * ({@code assignment.view-provider-pay}): the pay shown to the provider (Q19). CANDIDATE_DETAILS
 * ({@code assignment.search-candidates}): the rank, score, distance and continuity of an automatic
 * run's candidates (P1.C3-C Q10).
 */
public enum AssignmentWithheldSection {

	VETTING_DETAILS, SERVICE_LOCATION, PAY, CANDIDATE_DETAILS

}

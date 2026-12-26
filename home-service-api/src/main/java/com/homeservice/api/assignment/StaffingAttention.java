package com.homeservice.api.assignment;

/**
 * Why a slot needs staff, derived from the current records (assignment.yaml StaffingAttention).
 * P1.C1b-1 derives the codes its own records decide; the ones that come from other modules' events
 * and the automatic runs are added with them.
 */
public enum StaffingAttention {

	LAST_OFFER_DECLINED, LAST_OFFER_EXPIRED, PROVIDER_WITHDREW, PROVIDER_NOT_ELIGIBLE, PROVIDER_SUSPENDED,
	PROVIDER_ON_LEAVE, PROVIDER_UNAVAILABLE, HOLD_CONVERSION_FAILED, OVERRIDE_APPROVAL_PENDING,
	OVERRIDE_APPROVAL_REJECTED, REPLACEMENT_DECLINED, OCCURRENCE_RETIMED, AGREEMENT_NOT_ACTIVE, AGREEMENT_ENDED,
	EXTENSION_NOT_COVERED, EXTENSION_OVER_WORK_LIMIT, AUTOMATIC_RUN_HANDED_OVER

}

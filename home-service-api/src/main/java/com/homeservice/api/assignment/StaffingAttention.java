package com.homeservice.api.assignment;

/**
 * Why a slot needs staff, derived from the current records (assignment.yaml StaffingAttention).
 * {@link StaffingService} derives the codes of the slot's assignments, the ACCEPTED provider's
 * standing and the agreement; those of booking holds, override approvals, leave and availability,
 * extensions and automatic runs come with those parts (later P1.C1 parts, P1.C3).
 */
public enum StaffingAttention {

	LAST_OFFER_DECLINED, LAST_OFFER_EXPIRED, PROVIDER_WITHDREW, PROVIDER_NOT_ELIGIBLE, PROVIDER_SUSPENDED,
	PROVIDER_ON_LEAVE, PROVIDER_UNAVAILABLE, HOLD_CONVERSION_FAILED, OVERRIDE_APPROVAL_PENDING,
	OVERRIDE_APPROVAL_REJECTED, REPLACEMENT_DECLINED, OCCURRENCE_RETIMED, AGREEMENT_NOT_ACTIVE, AGREEMENT_ENDED,
	EXTENSION_NOT_COVERED, EXTENSION_OVER_WORK_LIMIT, AUTOMATIC_RUN_HANDED_OVER

}

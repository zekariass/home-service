package com.homeservice.api.fulfilment;

/**
 * The verification of an accepted check-in, a status domain of its own (fulfilment.yaml, "Check-in
 * verification"; {@link CheckInVerificationLifecycle}): VERIFIED by the customer's code or QR value or
 * by operations; PENDING_VERIFICATION, a GPS check-in awaiting operations; REJECTED by operations.
 */
public enum CheckInVerification {

	VERIFIED, PENDING_VERIFICATION, REJECTED

}

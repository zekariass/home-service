package com.homeservice.api.scheduling.agreement;

/**
 * Why an occurrence is locked against plan regeneration, besides starting within the lock window
 * (Design §15.7: a plan change regenerates only future occurrences "not already assigned,
 * notified or billed"). The modules that assign, notify and invoice set and clear these with
 * {@link AgreementService#lock} and {@link AgreementService#unlock}.
 */
public enum LockReason {

	/** A provider is assigned (provider assignment, P1.C1). */
	ASSIGNED,

	/** The customer has been told about this occurrence (notifications, P0.14). */
	CUSTOMER_NOTIFIED,

	/** The occurrence is on an invoice (billing, P0.26). */
	INVOICED

}

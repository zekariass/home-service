package com.homeservice.api.billing;

/** Why staff revoked a payment link. */
public enum PaymentLinkRevocationReason {

	SENT_TO_WRONG_RECIPIENT, REPLACED, CUSTOMER_REQUEST, OTHER

}

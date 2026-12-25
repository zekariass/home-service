package com.homeservice.api.billing;

/** Who created a payment link. */
public enum PaymentLinkOrigin {

	/** Staff, in Admin. */
	STAFF,

	/** The system, for a payment reminder (Design §6.3), at send time. */
	PAYMENT_REMINDER

}

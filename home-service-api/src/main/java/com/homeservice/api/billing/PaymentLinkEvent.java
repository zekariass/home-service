package com.homeservice.api.billing;

/** The events of the payment link transition table ({@code PaymentLinkLifecycle}). */
public enum PaymentLinkEvent {

	/** The link's expiry passed (timer). */
	EXPIRE,

	/** Staff revoked the link. */
	REVOKE

}

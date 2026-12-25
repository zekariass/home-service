package com.homeservice.api.billing;

/**
 * Where a payment link is in its lifecycle (contract {@code PaymentLinkStatus}). Changed only
 * through the link's transition table ({@code PaymentLinkLifecycle}). A link whose expiry has
 * passed counts as expired before its expiry timer has run.
 */
public enum PaymentLinkStatus {

	/** Opens the checkout of its invoice until it expires. */
	ACTIVE,

	/** Its expiry passed. Final. */
	EXPIRED,

	/** Staff revoked it. Final. */
	REVOKED

}

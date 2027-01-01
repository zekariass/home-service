package com.homeservice.api.promotions;

/**
 * A grant's lifecycle (promotions.yaml ServiceCreditGrantStatus). Changed only through
 * {@link ServiceCreditGrantLifecycle#TABLE}.
 */
public enum ServiceCreditGrantStatus {

	/** Goodwill above the approval threshold, waiting for a checker; not spendable. */
	PENDING_APPROVAL,

	/** Spendable until it expires; what remains may be partly held at an open checkout. */
	ACTIVE,

	/** Every part spent. */
	EXHAUSTED,

	/** Its expiry passed; what remained was forfeited. */
	EXPIRED,

	/** Staff removed what remained. */
	REVOKED,

	/** A checker rejected it; it was never spendable. */
	REJECTED

}

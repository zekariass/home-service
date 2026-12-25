package com.homeservice.api.assignment;

/**
 * Why a hold was released before it expired, recorded with its status history (codes only).
 */
public enum HoldReleaseReason {

	/** A newer version of the booking offer was sent. */
	OFFER_VERSION_SUPERSEDED,

	/** Staff withdrew the booking offer version. */
	OFFER_VERSION_WITHDRAWN,

	/** The customer rejected the booking offer version. */
	OFFER_VERSION_REJECTED

}

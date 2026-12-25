package com.homeservice.api.booking;

/** The events of an offer version's transition table ({@code OfferLifecycle}). */
enum OfferEvent {

	SEND, SUPERSEDE, ACCEPT, REJECT, EXPIRE,

	/** Staff withdraw the SENT version, or discard the open draft. */
	WITHDRAW,

	/**
	 * The system withdraws a version because its request was withdrawn or declined: unlike
	 * {@link #WITHDRAW}, the request does not go back to review (it has already moved on).
	 */
	WITHDRAW_WITH_REQUEST

}

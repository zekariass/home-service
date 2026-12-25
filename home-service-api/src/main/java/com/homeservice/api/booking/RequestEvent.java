package com.homeservice.api.booking;

/** The events of the request's transition table ({@code RequestLifecycle}). */
enum RequestEvent {

	/** The customer submits their own draft. */
	SUBMIT,

	/** Staff submit a draft they started for the customer (Plan P1.A1b). */
	SUBMIT_ON_BEHALF,

	START_REVIEW, REQUEST_CLARIFICATION, RESPOND, OFFER_SENT, OFFER_ACCEPTED, OFFER_REJECTED, OFFER_WITHDRAWN,
	OFFER_EXPIRED, WITHDRAW, DECLINE

}

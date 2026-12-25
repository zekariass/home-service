package com.homeservice.api.booking;

/**
 * Which service-level target a request's SLA due time refers to (Design §8.3): the first response
 * to a new request, or the offer due on a request under review.
 */
public enum SlaKind {

	FIRST_RESPONSE, QUOTE

}

package com.homeservice.api.booking;

/** Where a version of an offer is in its lifecycle (Design §8.5). */
public enum OfferStatus {

	DRAFT, SENT, ACCEPTED, REJECTED, EXPIRED, WITHDRAWN, SUPERSEDED

}

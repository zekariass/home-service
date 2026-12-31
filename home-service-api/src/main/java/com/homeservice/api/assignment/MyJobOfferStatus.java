package com.homeservice.api.assignment;

/**
 * A job offer as the provider sees it (contract schema {@code MyJobOfferStatus}): OPEN while it can
 * be answered, then ACCEPTED, DECLINED, EXPIRED or NO_LONGER_AVAILABLE (withdrawn by staff, ended
 * with the visit, or later released; never why).
 */
public enum MyJobOfferStatus {
	OPEN, ACCEPTED, DECLINED, EXPIRED, NO_LONGER_AVAILABLE
}

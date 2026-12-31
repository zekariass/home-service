package com.homeservice.api.promotions;

/** Why a hold was released (promotions.yaml DiscountReleaseReason). */
public enum DiscountReleaseReason {

	REMOVED, HOLD_EXPIRED, PROMOTION_NOT_ACTIVE, CREDIT_UNAVAILABLE, INVOICE_CLOSED, REPLACED

}

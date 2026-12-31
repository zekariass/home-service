package com.homeservice.api.promotions;

/** Which limit cut a discount below what its terms alone give (promotions.yaml DiscountCap). */
public enum DiscountCap {

	MAXIMUM_DISCOUNT, ELIGIBLE_BASE, MINIMUM_AMOUNT_TO_PAY, AVAILABLE_CREDIT, REQUESTED_AMOUNT

}

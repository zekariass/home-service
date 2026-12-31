package com.homeservice.api.promotions;

/**
 * A promotion's lifecycle (promotions.yaml, STATE MACHINES). Changed only through
 * {@link PromotionLifecycle#TABLE}.
 */
public enum PromotionStatus {

	DRAFT, PENDING_APPROVAL, ACTIVE, PAUSED, ENDED

}

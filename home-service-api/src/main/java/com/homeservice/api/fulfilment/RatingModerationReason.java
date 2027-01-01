package com.homeservice.api.fulfilment;

/**
 * Why staff hid or restored a rating (fulfilment.yaml {@code RatingModerationReason}).
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q13; https://github.com/zekariass/home-service/pull/46): the moderation
 * reasons are the contract's placeholders.
 */
public enum RatingModerationReason {

	ABUSIVE, CONTAINS_PERSONAL_DATA, NOT_ABOUT_THE_VISIT, RESTORED_AFTER_REVIEW, OTHER

}
